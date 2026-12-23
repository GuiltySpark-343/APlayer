package remix.myplayer.sync

import android.Manifest.permission.READ_EXTERNAL_STORAGE
import android.Manifest.permission.READ_MEDIA_AUDIO
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.security.GeneralSecurityException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import remix.myplayer.data.prefs.SettingPrefs
import remix.myplayer.repo.SongRepository

@HiltViewModel
internal class SyncViewModel @Inject constructor(val sync: SyncController) : ViewModel()

internal val musicPermission: String
  get() = if (Build.VERSION.SDK_INT >= 33) READ_MEDIA_AUDIO else READ_EXTERNAL_STORAGE

/** One owner across navigation, rotations, the foreground notification and both entry points. */
@Singleton
internal class SyncController @Inject constructor(
  @ApplicationContext private val context: Context,
  private val settings: SettingPrefs,
  private val songs: SongRepository
) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val client = LanClient()
  private val network = HomeNetwork(context)
  private val storage = SyncState(context)
  private val state = MutableStateFlow(SyncUi())
  val ui = state.asStateFlow()
  private var active: Job? = null
  private var cache: Manifest? = null

  @Synchronized
  private fun run(foreground: Boolean = false, block: suspend () -> Unit) {
    if (active?.isCompleted == false) return
    state.update { it.copy(progress = SyncProgress(SyncPhase.CONNECT), error = null, foreground = foreground) }
    if (foreground) {
      try {
        ContextCompat.startForegroundService(context, Intent(context, LibrarySyncService::class.java))
      } catch (_: RuntimeException) {
        state.update { it.copy(foreground = false) }
      }
    }
    val job = scope.launch(start = CoroutineStart.LAZY) {
      try {
        block()
      } catch (e: Exception) {
        fail(errorCode(e))
      }
    }
    active = job
    job.invokeOnCompletion { cause ->
      state.update {
        it.copy(
          loaded = true, progress = null, foreground = false,
          error = if (cause is CancellationException) "cancelled" else it.error
        )
      }
    }
    job.start()
  }

  @Synchronized fun cancel() {
    active?.cancel()
  }

  fun fail(code: String?) {
    state.update { it.copy(error = code) }
  }

  fun enter(startSync: Boolean) {
    if (state.value.busy) return
    val start = state.value.shouldStart(startSync)
    run(foreground = start) {
      if (!state.value.loaded) {
        val saved = storage.connection()
        val history = storage.read(saved)
        state.update { it.copy(loaded = true, connection = saved, history = history, error = history.problem) }
      }
      if (start && state.value.ready) synchronize(true)
    }
  }

  fun discover() = run {
    val nearby = network.discover()
    state.update { it.copy(nearby = nearby, searched = true) }
  }

  fun verify(address: String, name: String) = run {
    val peer = NearbyComputer.manual(address, name)
    network.check(peer.address)
    val endpoint = client.inspect(peer.address, peer.port, peer.host)
    state.update { it.copy(verify = endpoint) }
  }

  fun dismissVerification() {
    state.update { it.copy(verify = null, error = null) }
  }

  fun pairManually(code: String) = run {
    val endpoint = state.value.verify ?: throw SyncProblem("invalid_endpoint")
    pair(PairTicket(endpoint, code.trim()))
  }

  fun pairQr(payload: String) = run { pair(client.ticket(payload)) }

  private suspend fun pair(ticket: PairTicket) {
    network.check(ticket.endpoint.address)
    val name = Build.MODEL?.trim()?.take(64).orEmpty().ifBlank { "APlayer" }
    val device = try {
      client.pair(ticket, name)
    } catch (e: RemoteFailure) {
      if (e.status == 401) throw SyncProblem("expired_ticket")
      throw e
    }
    cache = null
    saveConnection(state.value.connection.copy(computer = device))
  }

  fun chooseFolder(uri: Uri) = run {
    val id = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
    if (uri.scheme != "content" || uri.authority != "com.android.externalstorage.documents" ||
      id.isNullOrBlank() || id.substringAfter(':', "").isBlank()) throw SyncProblem("invalid_tree")
    context.contentResolver.takePersistableUriPermission(
      uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    )
    saveConnection(state.value.connection.copy(tree = uri.toString()))
  }

  private fun saveConnection(connection: SyncConnection) {
    storage.remember(connection)
    val history = storage.read(connection)
    state.update {
      it.copy(connection = connection, history = history, verify = null, searched = false, nearby = emptyList(),
        result = null, preview = null, songs = emptyList(), error = history.problem)
    }
  }

  fun disconnect() = run {
    val old = state.value.connection
    storage.forget(old)
    cache = null
    saveConnection(SyncConnection(tree = old.tree))
  }

  fun check(automatic: Boolean) = run(foreground = true) { synchronize(automatic) }

  private suspend fun synchronize(automatic: Boolean) {
    val original = state.value.connection
    val computer = original.computer ?: throw SyncProblem("pair_lost")
    state.update { it.copy(preview = null, result = null, songs = emptyList(), error = null) }
    val (engine, inspection) = try {
      inspect(original)
    } catch (e: IOException) {
      // Never replay a transfer. Discovery is only used before showing or starting a new plan.
      if (e is RemoteFailure || e is PhoneFailure || (e is SyncProblem && e.reason != "same_wifi")) throw e
      val peer = network.discover(computer.endpoint.host).firstOrNull() ?: throw e
      val endpoint = computer.endpoint.copy(address = peer.address, port = peer.port)
      val updated = original.copy(computer = computer.copy(endpoint = endpoint))
      inspect(updated).also {
        storage.remember(updated)
        state.update { current -> current.copy(connection = updated) }
      }
    }
    if (automatic && !inspection.plan.initial) {
      transfer(engine, inspection, SyncMode.DAILY)
    } else {
      state.update { it.copy(preview = inspection, history = inspection.history) }
    }
  }

  private suspend fun inspect(connection: SyncConnection): Pair<SyncEngine, Inspection> {
    val peer = connection.computer ?: throw SyncProblem("pair_lost")
    network.check(peer.endpoint.address)
    val engine = engine(connection)
    return engine to engine.inspect()
  }

  fun selectVersions(keys: Set<String>) {
    state.update { if (it.busy) it else it.copy(preview = it.preview?.choose(keys)) }
  }

  fun leavePreview() {
    state.update { if (it.busy) it else it.copy(preview = null, error = null) }
  }

  fun confirm(mode: SyncMode, ids: Set<String>? = null) = run(foreground = true) {
    val current = state.value
    val inspection = current.preview ?: throw SyncProblem("check_again")
    val peer = current.connection.computer ?: throw SyncProblem("pair_lost")
    network.check(peer.endpoint.address)
    transfer(engine(current.connection), inspection, mode, ids)
  }

  fun endBatch() = run {
    val connection = state.value.connection
    network.check(connection.computer?.endpoint?.address ?: throw SyncProblem("pair_lost"))
    engine(connection).cancelBatch()
    synchronize(false)
  }

  fun refreshIndex() = run(foreground = true) {
    val history = try {
      engine(state.value.connection).refreshIndex()
    } finally {
      settings.syncMedia.notifyChanged()
    }
    val visible = visibleSongs(history)
    state.update {
      it.copy(history = history, songs = visible, preview = null,
        result = it.result?.copy(waiting = history.indexing.size, additions = history.additions))
    }
  }

  private suspend fun transfer(
    engine: SyncEngine, inspection: Inspection, mode: SyncMode, ids: Set<String>? = null
  ) {
    try {
      val result = engine.transfer(inspection, mode, ids)
      val visible = visibleSongs(state.value.history)
      state.update { it.copy(result = result, songs = visible, preview = null, error = null) }
    } catch (e: Exception) {
      if (inspection.history != state.value.history || (e is SyncProblem && e.reason == "check_again")) {
        state.update { it.copy(preview = null) }
      }
      throw e
    } finally {
      if (inspection.history != state.value.history) settings.syncMedia.notifyChanged()
    }
  }

  private fun visibleSongs(history: SyncHistory): List<remix.myplayer.data.model.audio.Song> {
    val entries = history.additions.filter { it.source.kind == "audio" }.associateBy { it.local.mediaId }
    if (entries.isEmpty()) return emptyList()
    return songs.allSongs().filter { song ->
      val entry = entries[song.id] ?: return@filter false
      song.size == entry.source.size && (entry.local.absolutePath == null || entry.local.absolutePath == song.data)
    }
  }

  private fun engine(connection: SyncConnection): SyncEngine {
    if (ContextCompat.checkSelfPermission(context, musicPermission) != PackageManager.PERMISSION_GRANTED)
      throw SyncProblem("media_permission")
    val computer = connection.computer ?: throw SyncProblem("pair_lost")
    val tree = Uri.parse(connection.tree ?: throw SyncProblem("invalid_tree"))
    val phone = AndroidPhoneLibrary(context, tree, settings)
    val peer = client.connect(computer)
    val remote = object : RemoteLibrary by peer {
      override suspend fun manifest(version: String): Manifest {
        cache?.takeIf { it.version == version && it.libraryId == computer.libraryId && it.complete }?.let { return it }
        return peer.manifest(version).also { if (it.complete) cache = it }
      }
    }
    var history = storage.read(connection)
    return SyncEngine(remote, phone,
      scope = SyncScope(computer.libraryId, computer.deviceId, tree.toString()),
      read = { history },
      write = { next ->
        storage.write(connection, next)
        history = next
        state.update { it.copy(history = next) }
      },
      onIndexed = { settings.syncMedia.remember(it) },
      progress = { step -> state.update { it.copy(progress = step) } }
    )
  }
}

internal fun errorCode(error: Exception): String = when (error) {
  is CancellationException -> "cancelled"
  is SyncProblem -> error.reason
  is PhoneFailure -> error.reason
  is RemoteFailure -> when (error.status) {
    401 -> "pair_lost"
    403 -> "receive_disabled"
    404, 409 -> "check_again"
    422 -> "digest_mismatch"
    507 -> "computer_space"
    else -> error.code
  }
  is GeneralSecurityException -> "pair_lost"
  is SecurityException -> "permission_denied"
  is java.net.SocketTimeoutException -> "timeout"
  is IOException -> "connection_failed"
  else -> "interrupted"
}
