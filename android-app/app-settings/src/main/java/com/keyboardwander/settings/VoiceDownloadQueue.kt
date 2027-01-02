package com.keyboardwander.settings

import android.content.Context
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.OfflineModelRegistry
import com.keyboardwander.ipc.TinyAsrCatalog
import java.lang.ref.WeakReference
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure Kotlin FIFO queue backing sequential voice pack downloads across both
 * [VoiceModelDownloader.Pack] (`X-ASR` / `Qwen3-ASR`) and [TinyAsrCatalog.PackSpec] (12 packs).
 * Zero Android dependencies so all queue transitions are covered by JVM unit tests.
 */
internal class VoiceDownloadQueueState {

    sealed interface Entry {
        val key: String
        val displayName: String

        data class MainPack(
            val pack: VoiceModelDownloader.Pack,
            val selectOnComplete: Boolean,
            val notifyBackgroundProgress: Boolean,
        ) : Entry {
            override val key: String get() = mainKey(pack)
            override val displayName: String get() = pack.localizedDisplayName()
        }

        data class TinyPack(
            val pack: TinyAsrCatalog.PackSpec,
        ) : Entry {
            override val key: String get() = tinyKey(pack)
            override val displayName: String get() = pack.localizedDisplayName()
        }
    }

    enum class EnqueueOutcome {
        STARTED,
        QUEUED,
        ALREADY_ACTIVE,
        ALREADY_QUEUED,
    }

    data class EnqueueResult(
        val outcome: EnqueueOutcome,
        val position: Int = 0,
    )

    private val lock = Any()
    private val queue = ArrayDeque<Entry>()

    fun tryEnqueue(entry: Entry, activeKey: String?): EnqueueResult = synchronized(lock) {
        if (activeKey == entry.key) {
            return EnqueueResult(EnqueueOutcome.ALREADY_ACTIVE, 0)
        }
        val existingIdx = queue.indexOfFirst { it.key == entry.key }
        if (existingIdx >= 0) {
            return EnqueueResult(EnqueueOutcome.ALREADY_QUEUED, existingIdx + 1)
        }
        if (activeKey == null && queue.isEmpty()) {
            return EnqueueResult(EnqueueOutcome.STARTED, 0)
        }
        queue.addLast(entry)
        return EnqueueResult(EnqueueOutcome.QUEUED, queue.size)
    }

    fun requeueFront(entry: Entry) = synchronized(lock) {
        if (queue.none { it.key == entry.key }) {
            queue.addFirst(entry)
        }
    }

    fun pollNext(): Entry? = synchronized(lock) {
        if (queue.isEmpty()) null else queue.removeFirst()
    }

    fun removeQueued(key: String): Entry? = synchronized(lock) {
        val idx = queue.indexOfFirst { it.key == key }
        if (idx < 0) return null
        val removed = queue[idx]
        queue.removeAt(idx)
        removed
    }

    fun positionOf(key: String): Int = synchronized(lock) {
        val idx = queue.indexOfFirst { it.key == key }
        if (idx >= 0) idx + 1 else 0
    }

    fun size(): Int = synchronized(lock) { queue.size }

    fun snapshot(): List<Entry> = synchronized(lock) { queue.toList() }

    fun clear() = synchronized(lock) { queue.clear() }

    companion object {
        fun mainKey(pack: VoiceModelDownloader.Pack): String = "main:${pack.id}"
        fun tinyKey(pack: TinyAsrCatalog.PackSpec): String = "tiny:${pack.id}"
    }
}

/**
 * Process-scoped sequential FIFO queue coordinating [VoiceModelDownloader] (`X-ASR` / `Qwen3-ASR`)
 * and [TinyAsrPackDownloader] (12 TinyASR packs) so users can tap multiple packs without waiting.
 *
 * Strictly confined to `:app-settings`. Holds only `applicationContext` and a [WeakReference] to
 * [SettingsDownloadCoordinator] to avoid leaking Activities.
 */
object VoiceDownloadQueue {

    private val queueState = VoiceDownloadQueueState()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val pumping = AtomicBoolean(false)

    @Volatile private var appCtx: Context? = null
    @Volatile private var coordinatorRef: WeakReference<SettingsDownloadCoordinator>? = null

    fun addListener(listener: () -> Unit) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    fun bindCoordinator(context: Context, coordinator: SettingsDownloadCoordinator?) {
        appCtx = context.applicationContext
        if (coordinator != null) {
            coordinatorRef = WeakReference(coordinator)
        }
    }

    internal fun activeKey(): String? = when {
        VoiceModelDownloader.isDownloading() ->
            VoiceModelDownloader.activeDownloadPack()?.let { VoiceDownloadQueueState.mainKey(it) }
        TinyAsrPackDownloader.isDownloading() ->
            TinyAsrPackDownloader.activeDownloadPack()?.let { VoiceDownloadQueueState.tinyKey(it) }
        else -> null
    }

    fun positionOfMain(pack: VoiceModelDownloader.Pack): Int =
        queueState.positionOf(VoiceDownloadQueueState.mainKey(pack))

    fun positionOfTiny(pack: TinyAsrCatalog.PackSpec): Int =
        queueState.positionOf(VoiceDownloadQueueState.tinyKey(pack))

    fun queuedCount(): Int = queueState.size()

    fun isMainQueued(pack: VoiceModelDownloader.Pack): Boolean = positionOfMain(pack) > 0

    fun isTinyQueued(pack: TinyAsrCatalog.PackSpec): Boolean = positionOfTiny(pack) > 0

    fun removeQueuedMain(pack: VoiceModelDownloader.Pack): Boolean {
        val removed = queueState.removeQueued(VoiceDownloadQueueState.mainKey(pack)) != null
        if (removed) notifyListeners()
        return removed
    }

    fun removeQueuedTiny(pack: TinyAsrCatalog.PackSpec): Boolean {
        val removed = queueState.removeQueued(VoiceDownloadQueueState.tinyKey(pack)) != null
        if (removed) notifyListeners()
        return removed
    }

    fun appendQueueSummary(baseStatus: String): String {
        val count = queueState.size()
        if (count <= 0) return baseStatus
        return AppI18n.tf(
            "dl.queue.summary",
            "{active}（另 {count} 項排隊中）",
            "active" to baseStatus,
            "count" to count,
        )
    }

    internal fun enqueueMain(
        context: Context,
        coordinator: SettingsDownloadCoordinator?,
        pack: VoiceModelDownloader.Pack,
        selectOnComplete: Boolean,
        notifyBackgroundProgress: Boolean,
    ): VoiceDownloadQueueState.EnqueueResult = enqueueInternal(
        context = context,
        coordinator = coordinator,
        entry = VoiceDownloadQueueState.Entry.MainPack(pack, selectOnComplete, notifyBackgroundProgress),
    )

    internal fun enqueueTiny(
        context: Context,
        coordinator: SettingsDownloadCoordinator?,
        pack: TinyAsrCatalog.PackSpec,
    ): VoiceDownloadQueueState.EnqueueResult = enqueueInternal(
        context = context,
        coordinator = coordinator,
        entry = VoiceDownloadQueueState.Entry.TinyPack(pack),
    )

    private fun enqueueInternal(
        context: Context,
        coordinator: SettingsDownloadCoordinator?,
        entry: VoiceDownloadQueueState.Entry,
    ): VoiceDownloadQueueState.EnqueueResult {
        val ctx = context.applicationContext
        appCtx = ctx
        if (coordinator != null) {
            coordinatorRef = WeakReference(coordinator)
        }
        val res = queueState.tryEnqueue(entry, activeKey())
        when (res.outcome) {
            VoiceDownloadQueueState.EnqueueOutcome.STARTED -> {
                val started = startEntry(ctx, entry)
                if (!started) {
                    // Another download claimed the slot in the same microsecond; keep item queued at front.
                    val act = activeKey()
                    if (act != null && act != entry.key) {
                        queueState.requeueFront(entry)
                        notifyListeners()
                        return VoiceDownloadQueueState.EnqueueResult(
                            VoiceDownloadQueueState.EnqueueOutcome.QUEUED,
                            queueState.positionOf(entry.key).coerceAtLeast(1),
                        )
                    }
                    if (act == entry.key) {
                        return VoiceDownloadQueueState.EnqueueResult(VoiceDownloadQueueState.EnqueueOutcome.ALREADY_ACTIVE, 0)
                    }
                }
                notifyListeners()
            }
            VoiceDownloadQueueState.EnqueueOutcome.QUEUED -> {
                notifyListeners()
                // In case the active download finished right between activeKey() and tryEnqueue().
                pumpNext()
            }
            VoiceDownloadQueueState.EnqueueOutcome.ALREADY_ACTIVE,
            VoiceDownloadQueueState.EnqueueOutcome.ALREADY_QUEUED,
            -> Unit
        }
        return res
    }

    internal fun pumpNext() {
        if (!pumping.compareAndSet(false, true)) return
        try {
            val ctx = appCtx ?: return
            while (activeKey() == null) {
                val next = queueState.pollNext() ?: break
                if (isAlreadyInstalled(ctx, next)) {
                    continue
                }
                val started = startEntry(ctx, next)
                if (!started) {
                    if (activeKey() != null) {
                        queueState.requeueFront(next)
                        break
                    }
                } else {
                    break
                }
            }
        } finally {
            pumping.set(false)
            notifyListeners()
        }
    }

    private fun isAlreadyInstalled(ctx: Context, entry: VoiceDownloadQueueState.Entry): Boolean = when (entry) {
        is VoiceDownloadQueueState.Entry.MainPack -> OfflineModelRegistry.isEngineReady(ctx, entry.pack.engineMode)
        is VoiceDownloadQueueState.Entry.TinyPack -> entry.pack.id in OfflineModelRegistry.installedTinyAsrPackIds(ctx)
    }

    private fun startEntry(ctx: Context, entry: VoiceDownloadQueueState.Entry): Boolean = when (entry) {
        is VoiceDownloadQueueState.Entry.MainPack -> {
            val coord = coordinatorRef?.get()
            val viaCoord = coord?.startVoiceDownload(
                pack = entry.pack,
                selectOnComplete = entry.selectOnComplete,
                notifyBackgroundProgress = entry.notifyBackgroundProgress,
            ) ?: false
            if (viaCoord) {
                true
            } else if (activeKey() == null) {
                // Headless continuation if SettingsActivity was destroyed while another pack was downloading.
                VoiceModelDownloader.startDownload(
                    context = ctx,
                    pack = entry.pack,
                    notifyBackgroundProgress = entry.notifyBackgroundProgress,
                    callback = null,
                )
            } else {
                false
            }
        }
        is VoiceDownloadQueueState.Entry.TinyPack -> {
            // Passes callback = null so TinyAsrPackDownloader keeps notifying whichever UI listener is currently bound.
            TinyAsrPackDownloader.startDownload(ctx, entry.pack, callback = null)
        }
    }

    private fun notifyListeners() {
        for (l in listeners) {
            runCatching { l() }
        }
    }
}
