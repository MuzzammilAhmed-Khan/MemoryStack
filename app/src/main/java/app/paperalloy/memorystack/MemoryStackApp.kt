package app.paperalloy.memorystack

import android.app.Application
import app.paperalloy.memorystack.data.AppDb

class MemoryStackApp : Application() {
    val db: AppDb by lazy { AppDb.open(this) }
}
