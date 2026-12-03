package com.darkvex.labu.ai.gf

import android.app.Application
import com.darkvex.labu.ai.gf.core.debug.LogCategory
import com.darkvex.labu.ai.gf.di.LabuContainer

class LabuApplication : Application() {

    val container: LabuContainer by lazy { LabuContainer(this) }

    override fun onCreate() {
        super.onCreate()
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                container.debugLogger.e(
                    LogCategory.CRASH,
                    "Uncaught.${thread.name}",
                    throwable.message ?: "Fatal uncaught exception",
                    throwable = throwable
                )
            }
            previousHandler?.uncaughtException(thread, throwable)
        }
        container.warmUpAsync()
    }
}
