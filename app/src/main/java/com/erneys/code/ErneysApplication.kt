package com.erneys.code

import android.app.Application
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore

/** The process, not an Activity, owns the one IDE and its actual native task scope. */
class ErneysApplication : Application() {
    private val ideStore = ViewModelStore()
    val ide: IdeModel by lazy {
        ViewModelProvider(ideStore, ViewModelProvider.AndroidViewModelFactory.getInstance(this))[IdeModel::class.java]
    }
    internal val backgroundTasks by lazy { BackgroundTaskController(this) }
}
