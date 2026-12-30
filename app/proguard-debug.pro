# Keep debug stack traces readable while shrinking unused code and resources.
-dontobfuscate
-keepattributes SourceFile,LineNumberTable

# The instrumented test runner shares the app's Kotlin runtime.
-keep class kotlin.** { *; }
-keep class kotlinx.coroutines.** { *; }
-keep class androidx.room.RoomDatabase { *; }
-keep interface androidx.sqlite.db.SupportSQLiteOpenHelper { *; }
-keep interface androidx.sqlite.db.SupportSQLiteDatabase { *; }
-keep class androidx.datastore.preferences.core.PreferenceDataStoreFactory { *; }
-keep class androidx.compose.ui.platform.** { *; }
-keep class androidx.compose.runtime.** { *; }
-keep interface androidx.compose.ui.node.RootForTest { *; }
-keep class androidx.compose.ui.semantics.** { *; }

# Compile-time-only Error Prone annotations reference the JDK model API.
-dontwarn javax.lang.model.element.Modifier

# Compose instrumentation calls these from the separate test APK.
-keep interface androidx.compose.ui.layout.LayoutInfo { *; }
-keep class androidx.compose.ui.input.key.Key** { *; }
-keep class androidx.compose.ui.unit.DpRect { *; }
-keep interface androidx.compose.ui.unit.Density { *; }
-keep interface androidx.compose.ui.window.DialogWindowProvider { *; }
-keep class com.mytube.android.ui.downloads.DownloadsUiState { *; }
-keep class androidx.collection.IntSetKt { *; }
-keep class androidx.compose.ui.text.AnnotatedString { *; }
-keep class androidx.compose.ui.input.pointer.util.VelocityTracker { *; }
-keep class androidx.compose.ui.util.MathHelpersKt { *; }

# The Android test APK constructs the provider and calls generated Compose entry points.
-keep class androidx.lifecycle.ViewModelProvider** { *; }
-keep class com.mytube.android.ui.browser.BrowserTab { *; }
-keep class com.mytube.android.ui.browser.BrowserUiState { *; }
-keep class com.mytube.android.ui.browser.BrowserViewModel { *; }
-keep class com.mytube.android.ui.browser.StartingPoint { *; }
-keep class com.mytube.android.ui.browser.DetectedMedia { *; }
-keep class com.mytube.android.ui.browser.DestinationKt { *; }
-keep class com.mytube.android.ui.browser.DestinationToolbarKt { *; }

# The separate instrumentation APK also uses the default-argument bridges and
# single-argument publisher that the app itself need not call after a rename.
-keep interface com.mytube.android.data.download.DownloadRepository { *; }
-keep class com.mytube.android.data.download.DownloadRepository$DefaultImpls { *; }
-keep class com.mytube.android.download.MediaStorePublisher { public *; }
-keep class com.mytube.android.data.download.DownloadTask { public *; }
-keep class com.mytube.android.data.settings.DataStoreSettingsRepository { public *; }

# The offline screen fixtures call these Compose functions and constructors directly.
-keep class com.mytube.android.ui.theme.ThemeKt { public *; }
-keep class com.mytube.android.ui.browser.BrowserScreenKt { public *; }
-keep class com.mytube.android.ui.downloads.DownloadsScreenKt { public *; }
-keep class com.mytube.android.ui.library.LibraryScreenKt { public *; }
-keep class com.mytube.android.ui.library.LibraryViewModel { public *; }
-keep class com.mytube.android.data.browser.Bookmark { public *; }
-keep class com.mytube.android.data.browser.HistoryEntry { public *; }
-keep class androidx.compose.ui.unit.DensityKt { public *; }
-keep class androidx.compose.foundation.layout.SizeKt { public *; }
-keep class androidx.compose.foundation.layout.BoxKt { public *; }
-keep class androidx.activity.compose.LocalActivityResultRegistryOwner { public *; }

# Instrumented history and migration tests call the repositories and Room builders directly.
-keep class com.mytube.android.data.browser.RoomBrowserRepository { public *; }
-keep interface com.mytube.android.data.browser.BrowserRepository { *; }
-keep class com.mytube.android.data.browser.AppDatabase** { *; }
-keep class androidx.room.RoomDatabase$Builder { public *; }

# The offline picker fixtures use these constructors and composables directly.
-keep class com.mytube.android.ui.browser.PageImageGalleryKt { public *; }
-keep class com.mytube.android.ui.browser.ImageGalleryUiState { public *; }
-keep class com.mytube.android.ui.browser.DetectedPageImage { public *; }
