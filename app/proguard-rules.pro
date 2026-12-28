# Proguard / R8 rules for CampusFoldTracker

-keepattributes Signature,InnerClasses,EnclosingMethod

# Preserve enum values() / valueOf() for Room TypeConverters & reflection
-keepclassmembers class * extends java.lang.Enum {
    <fields>;
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# LiteRT-LM rules
-keep class com.google.ai.edge.litertlm.** { *; }
-dontwarn com.google.ai.edge.litertlm.**

# Room Database, Entities & DAOs
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao class * { *; }
-dontwarn androidx.room.paging.**

# SQLCipher
-keep class net.zetetic.** { *; }
-dontwarn net.zetetic.**

# Kotlin Coroutines
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepclassmembers class kotlinx.coroutines.** {
    volatile <fields>;
}
-dontwarn kotlinx.coroutines.**

# WorkManager Workers & Reflection Classes
-keep class androidx.work.ListenableWorker { *; }
-keep class androidx.work.CoroutineWorker { *; }
-keep class androidx.work.Worker { *; }
-keep class androidx.work.WorkerFactory { *; }
-keep class com.campusfold.tracker.worker.** { *; }
-keep class * extends androidx.work.Worker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class * extends androidx.work.CoroutineWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# Android Manifest Components
-keep class com.campusfold.tracker.MainActivity { *; }
-keep class com.campusfold.tracker.receiver.SmsReceiver { *; }
-keep class com.campusfold.tracker.ai.AiService { *; }
-keep class com.campusfold.tracker.service.GmailNotificationListenerService { *; }

# Parser Core
-keep class com.pennywiseai.parser.core.** { *; }

# PDFBox-Android (offline bank statement PDF parsing)
-keep class com.tom_roush.pdfbox.** { *; }
-keep class com.tom_roush.fontbox.** { *; }
-dontwarn com.tom_roush.pdfbox.**
-dontwarn com.tom_roush.fontbox.**
-dontwarn org.bouncycastle.**
-dontwarn java.awt.**
-dontwarn javax.imageio.**
-dontwarn org.slf4j.impl.StaticLoggerBinder

# OpenCSV (CSV/TSV statement parsing via CSVReaderBuilder & RFC4180ParserBuilder)
-keep class com.opencsv.CSVReader { *; }
-keep class com.opencsv.CSVReaderBuilder { *; }
-keep class com.opencsv.CSVParser { *; }
-keep class com.opencsv.CSVParserBuilder { *; }
-keep class com.opencsv.RFC4180Parser { *; }
-keep class com.opencsv.RFC4180ParserBuilder { *; }
-keep class com.opencsv.ICSVParser { *; }
-keep class com.opencsv.enums.** { *; }
-keep class com.opencsv.exceptions.** { *; }
-dontwarn com.opencsv.bean.**
-dontwarn org.apache.commons.beanutils.**
-dontwarn org.apache.commons.logging.**
-dontwarn java.beans.**
