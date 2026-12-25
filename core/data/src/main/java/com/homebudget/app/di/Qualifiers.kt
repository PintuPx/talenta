package com.homebudget.app.di

import javax.inject.Qualifier

/**
 * A [CoroutineScope] that lives as long as the app process: work that must finish after the screen or view model
 * that started it is gone (e.g. the widget and launcher icon update when the app goes to the background, row 247).
 */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApplicationScope

/**
 * The dispatcher for blocking work (file and JSON work of backups, Clear all data; rows 234, 240). Repositories take
 * it as a constructor parameter defaulting to `Dispatchers.IO`, so tests pass their test dispatcher.
 */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class IoDispatcher
