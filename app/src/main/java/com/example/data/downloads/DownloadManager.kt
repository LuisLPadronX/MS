package com.example.data.downloads

import android.content.Context
import android.net.ConnectivityManager
import com.example.data.model.AudioQuality
import com.example.data.model.MusicTrack
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/** Direct, downloadable audio source resolved by the existing extractor. */
data class DownloadSource(val url: String, val headers: Map<String, String>)

enum class DownloadStatus {
  QUEUED,
  DOWNLOADING,
  WAITING_FOR_WIFI,
  COMPLETED,
  FAILED,
  CANCELLED,
}

data class DownloadEntry(
  val track: MusicTrack,
  val status: DownloadStatus,
  val downloadedBytes: Long = 0L,
  val totalBytes: Long = 0L,
  val fileSizeBytes: Long = 0L,
  val downloadedAtEpochMs: Long = 0L,
  val error: String? = null,
) {
  /** 0f..1f, or null when the server did not report a content length. */
  val progress: Float?
    get() = downloadProgressFraction(downloadedBytes, totalBytes)
}

/** Pure progress fraction; null means "indeterminate". */
fun downloadProgressFraction(downloadedBytes: Long, totalBytes: Long): Float? =
  if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else null

/** Pure queue dedupe: first occurrence wins, order preserved. */
fun dedupeDownloadQueue(tracks: List<MusicTrack>): List<MusicTrack> =
  tracks.distinctBy { it.videoId }

/**
 * Explicit offline downloads (real downloads, not the auto-cache).
 *
 * Files live in private app storage (`filesDir/sonora_downloads`), never in
 * cacheDir: the system may purge cache, and a track the user explicitly
 * downloaded must still be there offline. [com.example.data.cache
 * .AudioCacheManager.getOfflineFile] checks this directory first, so a
 * downloaded track always plays from disk with no network and no extractor.
 *
 * Downloads run sequentially on an IO scope owned by the process-wide
 * instance in PlaybackBridge, so they survive UI death while the process
 * lives. There is no WorkManager in the project: if the process is killed
 * mid-download, the partial file is discarded on next start and the entry
 * can be retried from the downloads screen. No telemetry; the only network
 * traffic is the stream itself, resolved by the existing extractor.
 */
class DownloadManager(
  context: Context,
  private val resolveSource: suspend (MusicTrack, AudioQuality) -> DownloadSource?,
  private val client: OkHttpClient =
    OkHttpClient.Builder()
      .connectTimeout(10, TimeUnit.SECONDS)
      .readTimeout(30, TimeUnit.SECONDS)
      .followRedirects(true)
      .followSslRedirects(true)
      .build(),
) {
  private val appContext = context.applicationContext
  private val downloadRoot =
    File(appContext.filesDir, DOWNLOAD_DIR_NAME).apply { mkdirs() }
  private val indexFile = File(downloadRoot, INDEX_FILE_NAME)
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val mutex = Mutex()

  private val entries = linkedMapOf<String, DownloadEntry>()
  private val pendingQueue = ArrayDeque<String>()
  private var workerJob: Job? = null
  private var activeVideoId: String? = null

  /** When true, downloads wait instead of spending metered data. */
  @Volatile var wifiOnly: Boolean = false

  /** Quality used for new downloads; kept in sync with settings by the UI. */
  @Volatile var quality: AudioQuality = AudioQuality.HIGH

  private val _downloads = MutableStateFlow<List<DownloadEntry>>(emptyList())
  val downloads: StateFlow<List<DownloadEntry>> = _downloads.asStateFlow()

  init {
    loadIndexFromDiskSync()
    // A partial file from a killed process is not resumable (signed URLs
    // expire); discard it so the entry can be retried cleanly.
    downloadRoot.listFiles()?.forEach { if (it.name.endsWith(".tmp")) it.delete() }
    publishSnapshot()
  }

  fun isDownloaded(videoId: String): Boolean = downloadedFileFor(videoId) != null

  fun downloadedFileFor(videoId: String): File? {
    val file = audioFileFor(videoId)
    return if (file.exists() && file.length() > MIN_VALID_AUDIO_BYTES) file else null
  }

  fun totalDownloadedBytes(): Long =
    _downloads.value.filter { it.status == DownloadStatus.COMPLETED }.sumOf { it.fileSizeBytes }

  /** Enqueues one track; no-op if already downloaded or in flight. */
  fun enqueue(track: MusicTrack) {
    scope.launch {
      mutex.withLock {
        val existing = entries[track.videoId]
        when {
          downloadedFileFor(track.videoId) != null -> {
            if (existing?.status != DownloadStatus.COMPLETED) {
              entries[track.videoId] =
                DownloadEntry(
                  track = track,
                  status = DownloadStatus.COMPLETED,
                  fileSizeBytes = downloadedFileFor(track.videoId)?.length() ?: 0L,
                  downloadedAtEpochMs = existing?.downloadedAtEpochMs ?: System.currentTimeMillis(),
                )
              saveIndexLocked()
            }
          }
          existing?.status == DownloadStatus.QUEUED ||
            existing?.status == DownloadStatus.DOWNLOADING -> Unit
          else -> {
            entries[track.videoId] =
              DownloadEntry(track = track, status = DownloadStatus.QUEUED)
            if (track.videoId !in pendingQueue) pendingQueue.addLast(track.videoId)
          }
        }
      }
      publishSnapshot()
      ensureWorker()
    }
  }

  /** Enqueues a whole list (queue/genre/search results), deduped, in order. */
  fun enqueueAll(tracks: List<MusicTrack>) {
    dedupeDownloadQueue(tracks).forEach { enqueue(it) }
  }

  fun cancel(videoId: String) {
    scope.launch {
      mutex.withLock {
        pendingQueue.remove(videoId)
        if (activeVideoId == videoId) {
          workerJob?.cancel()
        }
        entries[videoId]?.let { entry ->
          if (entry.status != DownloadStatus.COMPLETED) {
            entries[videoId] =
              entry.copy(status = DownloadStatus.CANCELLED, downloadedBytes = 0L)
          }
        }
        File(downloadRoot, "$videoId.tmp").delete()
      }
      publishSnapshot()
      ensureWorker()
    }
  }

  fun retry(videoId: String) {
    val track = synchronized(entries) { entries[videoId]?.track } ?: return
    enqueue(track)
  }

  /** Deletes the downloaded file and its entry. Cache copies are untouched. */
  fun remove(videoId: String) {
    scope.launch {
      mutex.withLock {
        pendingQueue.remove(videoId)
        if (activeVideoId == videoId) workerJob?.cancel()
        audioFileFor(videoId).delete()
        File(downloadRoot, "$videoId.tmp").delete()
        entries.remove(videoId)
        saveIndexLocked()
      }
      publishSnapshot()
      ensureWorker()
    }
  }

  private fun ensureWorker() {
    if (workerJob?.isActive == true) return
    workerJob = scope.launch { processQueue() }
  }

  private suspend fun processQueue() {
    while (true) {
      val videoId =
        mutex.withLock {
          val next = pendingQueue.removeFirstOrNull()
          activeVideoId = next
          next
        } ?: break
      val entry = synchronized(entries) { entries[videoId] }
      if (entry == null || entry.status == DownloadStatus.CANCELLED) continue
      if (wifiOnly && isMeteredConnection()) {
        updateEntry(videoId) {
          it.copy(
            status = DownloadStatus.WAITING_FOR_WIFI,
            error = "Esperando Wi-Fi (descargas solo con Wi-Fi activado).",
          )
        }
        // Put it back at the head and stop: retrying in a loop would spin.
        // The user retries from the downloads screen once on Wi-Fi.
        mutex.withLock {
          if (videoId !in pendingQueue) pendingQueue.addFirst(videoId)
          activeVideoId = null
        }
        publishSnapshot()
        break
      }
      try {
        downloadOne(entry.track)
      } catch (cancelled: CancellationException) {
        File(downloadRoot, "$videoId.tmp").delete()
        updateEntry(videoId) {
          if (it.status == DownloadStatus.COMPLETED) it
          else it.copy(status = DownloadStatus.CANCELLED, downloadedBytes = 0L)
        }
        // Cancellation was for this track only; keep draining the queue.
        if (!currentCoroutineContext().isActive) {
          // Worker itself was cancelled: restart it if work remains.
          mutex.withLock { activeVideoId = null }
          publishSnapshot()
          ensureWorker()
          return
        }
      }
      mutex.withLock { if (activeVideoId == videoId) activeVideoId = null }
      publishSnapshot()
    }
  }

  private suspend fun downloadOne(track: MusicTrack) {
    updateEntry(track.videoId) {
      it.copy(status = DownloadStatus.DOWNLOADING, downloadedBytes = 0L, error = null)
    }
    publishSnapshot()
    val source =
      runCatching { resolveSource(track, quality) }.getOrNull()
    if (source == null) {
      updateEntry(track.videoId) {
        it.copy(
          status = DownloadStatus.FAILED,
          error = "Sin fuente descargable para esta pista (solo HLS o no disponible).",
        )
      }
      return
    }
    val targetFile = audioFileFor(track.videoId)
    val tempFile = File(downloadRoot, "${track.videoId}.tmp")
    var lastPublishedBytes = 0L
    val result =
      runCatching {
        val reqBuilder = Request.Builder().url(source.url).get()
        source.headers.forEach { (k, v) -> reqBuilder.header(k, v) }
        client.newCall(reqBuilder.build()).execute().use { resp ->
          if (!resp.isSuccessful) error("HTTP ${resp.code}")
          val body = resp.body ?: error("Respuesta vacía")
          val contentLength = body.contentLength()
          if (contentLength > MAX_SINGLE_FILE_BYTES) error("Archivo demasiado grande")
          updateEntry(track.videoId) { it.copy(totalBytes = contentLength.coerceAtLeast(0L)) }
          body.byteStream().use { input ->
            tempFile.outputStream().use { output ->
              val buffer = ByteArray(32 * 1024)
              var total = 0L
              while (true) {
                currentCoroutineContext().ensureActive()
                val read = input.read(buffer)
                if (read == -1) break
                total += read
                if (total > MAX_SINGLE_FILE_BYTES) error("Archivo demasiado grande")
                output.write(buffer, 0, read)
                if (total - lastPublishedBytes >= PROGRESS_STEP_BYTES) {
                  lastPublishedBytes = total
                  updateEntry(track.videoId) { it.copy(downloadedBytes = total) }
                  publishSnapshot()
                }
              }
              total
            }
          }
        }
      }
    result
      .onSuccess { total ->
        if (tempFile.exists() && tempFile.length() > MIN_VALID_AUDIO_BYTES) {
          if (targetFile.exists()) targetFile.delete()
          if (tempFile.renameTo(targetFile)) {
            mutex.withLock {
              entries[track.videoId] =
                DownloadEntry(
                  track = track,
                  status = DownloadStatus.COMPLETED,
                  downloadedBytes = total,
                  totalBytes = total,
                  fileSizeBytes = targetFile.length(),
                  downloadedAtEpochMs = System.currentTimeMillis(),
                )
              saveIndexLocked()
            }
            publishSnapshot()
            return
          }
        }
        tempFile.delete()
        updateEntry(track.videoId) {
          it.copy(status = DownloadStatus.FAILED, error = "Descarga incompleta.")
        }
      }
      .onFailure { err ->
        if (err is CancellationException) throw err
        tempFile.delete()
        updateEntry(track.videoId) {
          it.copy(
            status = DownloadStatus.FAILED,
            downloadedBytes = 0L,
            error = err.localizedMessage ?: "Error de red al descargar.",
          )
        }
      }
  }

  private fun isMeteredConnection(): Boolean {
    val cm =
      appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        ?: return false
    return runCatching { cm.isActiveNetworkMetered }.getOrDefault(false)
  }

  private fun updateEntry(videoId: String, transform: (DownloadEntry) -> DownloadEntry) {
    synchronized(entries) {
      entries[videoId]?.let { entries[videoId] = transform(it) }
    }
  }

  private fun audioFileFor(videoId: String): File = File(downloadRoot, "$videoId.audio")

  private fun publishSnapshot() {
    val list =
      synchronized(entries) {
        entries.values.sortedWith(
          compareBy<DownloadEntry> {
            when (it.status) {
              DownloadStatus.DOWNLOADING -> 0
              DownloadStatus.QUEUED, DownloadStatus.WAITING_FOR_WIFI -> 1
              DownloadStatus.FAILED, DownloadStatus.CANCELLED -> 2
              DownloadStatus.COMPLETED -> 3
            }
          }.thenByDescending { it.downloadedAtEpochMs }
        )
      }
    _downloads.value = list
  }

  private fun loadIndexFromDiskSync() {
    if (!indexFile.exists()) return
    runCatching {
      val arr = JSONArray(indexFile.readText())
      synchronized(entries) {
        entries.clear()
        for (i in 0 until arr.length()) {
          val o = arr.optJSONObject(i) ?: continue
          val videoId = o.optString("videoId", "")
          if (videoId.isBlank()) continue
          val file = downloadedFileFor(videoId) ?: continue
          val track =
            MusicTrack(
              videoId = videoId,
              title = o.optString("title", "Pista"),
              artist = o.optString("artist", "YouTube"),
              durationText = o.optString("durationText", ""),
              durationSeconds = o.optLong("durationSeconds", 0L),
              thumbnailUrl = o.optString("thumbnailUrl", ""),
            )
          entries[videoId] =
            DownloadEntry(
              track = track,
              status = DownloadStatus.COMPLETED,
              fileSizeBytes = file.length(),
              downloadedAtEpochMs = o.optLong("downloadedAtMs", 0L),
            )
        }
      }
    }
  }

  private fun saveIndexLocked() {
    runCatching {
      val arr = JSONArray()
      synchronized(entries) {
        entries.values
          .filter { it.status == DownloadStatus.COMPLETED }
          .forEach { entry ->
            arr.put(
              JSONObject().apply {
                put("videoId", entry.track.videoId)
                put("title", entry.track.title)
                put("artist", entry.track.artist)
                put("durationText", entry.track.durationText)
                put("durationSeconds", entry.track.durationSeconds)
                put("thumbnailUrl", entry.track.thumbnailUrl)
                put("downloadedAtMs", entry.downloadedAtEpochMs)
              }
            )
          }
      }
      indexFile.writeText(arr.toString())
    }
  }

  companion object {
    const val DOWNLOAD_DIR_NAME = "sonora_downloads"
    private const val INDEX_FILE_NAME = "downloads_index.json"
    private const val MIN_VALID_AUDIO_BYTES = 16 * 1024L
    private const val MAX_SINGLE_FILE_BYTES = 100L * 1024L * 1024L
    private const val PROGRESS_STEP_BYTES = 256L * 1024L
  }
}
