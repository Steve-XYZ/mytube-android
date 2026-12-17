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
