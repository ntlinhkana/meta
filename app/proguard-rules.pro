# Keep class names and line numbers for readable crash stack traces
-keepnames class ** { *; }
-keepattributes SourceFile,LineNumberTable
-ignorewarnings

# OkHttp / Jsoup / Coroutines / Lottie / Coil 3
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.jsoup.**
-keepclassmembers class * extends androidx.work.Worker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keepclassmembers class * extends androidx.work.CoroutineWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
