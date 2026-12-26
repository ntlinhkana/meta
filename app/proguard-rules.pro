# Keep class names and line numbers for readable crash stack traces
-keepnames class !scala.**,!com.kana.meta.scalacore.**,** { *; }
-keepnames,allowoptimization class com.kana.meta.scalacore.** { *; }
-keepattributes SourceFile,LineNumberTable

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
-keep class com.kana.meta.data.download.MetaDownloadWorker { *; }
-keep class com.kana.meta.data.download.MetaExportWorker { *; }
-keep class com.kana.meta.data.sync.MetaScrapeTagsWorker { *; }
-keep class com.kana.meta.data.storage.MetaAutoBackupWorker { *; }

# Coil 3 / Lottie / OkHttp
-keep class com.airbnb.lottie.** { *; }
-keep class coil3.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**

# Free Pascal JNI bridge
-keep class com.kana.meta.data.nativebridge.PascalEngine {
    native <methods>;
    *;
}

# Shizuku / AIDL opt-in root power bridge
-keep class rikka.shizuku.** { *; }
-dontwarn rikka.shizuku.**
-keep interface com.kana.meta.data.root.IRootShellService { *; }
-keep class com.kana.meta.data.root.IRootShellService$** { *; }
-keep class com.kana.meta.data.root.ShizukuUserService {
    public <init>();
    public <init>(android.content.Context);
    *;
}

# Scala 3.9 LTS runtime reflection & VarHandle safety (celebi flavor only; ignored on post28/pre28)
-dontwarn scala.**
-keepclassmembernames class scala.** {
    public static final ** MODULE$;
    private volatile long *$lzy*;
    private volatile java.lang.Object *$lzy*;
}
-keepclassmembernames class com.kana.meta.scalacore.** {
    public static final ** MODULE$;
    private volatile long *$lzy*;
    private volatile java.lang.Object *$lzy*;
}
