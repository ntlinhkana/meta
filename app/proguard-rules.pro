# Keep class names and line numbers for readable crash stack traces
-keepnames class ** { *; }
-keepattributes SourceFile,LineNumberTable
-ignorewarnings

# PersistentCookieJar Java serialization for Login.xml compatibility
-keep class com.franmontiel.persistentcookiejar.persistence.SerializableCookie {
    private static final long serialVersionUID;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
    *;
}

# WorkManager workers and launcher aliases
-keepclassmembers class * extends androidx.work.Worker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keepclassmembers class * extends androidx.work.CoroutineWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class com.maxwai.nclientv3.data.download.MetaDownloadWorker { *; }
-keep class com.maxwai.nclientv3.data.download.MetaExportWorker { *; }
-keep class com.maxwai.nclientv3.data.sync.MetaScrapeTagsWorker { *; }
-keep class com.maxwai.nclientv3.components.launcher.** { *; }

# Coil 3 / Lottie / OkHttp / Jsoup
-keep class com.airbnb.lottie.** { *; }
-keep class coil3.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.jsoup.**
-dontwarn javax.annotation.**
