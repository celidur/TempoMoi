package com.celidur.tempomoi

import android.app.Application
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import uniffi.tempomoi_ffi.Store

class TempoMoiApp : Application() {
    val storage by lazy { Storage(this) }
    val appearance by lazy { Appearance(this) }
    val backups by lazy { BackupFiles(this) }
    val ringer by lazy { Ringer(this) }
    val reminders by lazy { Reminders(this, ringer) }

    /** Pour le travail qui survit aux écrans, comme répondre à une notification. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
}

/** Seul accès au cœur Rust : un appel à la fois, hors du fil d'affichage. */
class Storage(app: Application) {
    private val dispatcher = Dispatchers.IO.limitedParallelism(1)
    private val store by lazy { Store.open(File(app.filesDir, "tempomoi.db").path) }

    // NonCancellable : une modification demandée juste avant de quitter l'app doit aboutir.
    suspend fun <T> run(block: Store.() -> T): T =
        withContext(NonCancellable + dispatcher) { store.block() }
}
