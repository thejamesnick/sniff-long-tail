-dontwarn org.bouncycastle.**
-dontwarn okhttp3.**
# WorkManager's Room database is created by reflection; R8 must keep its no-arg constructor.
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-keep class androidx.work.impl.WorkDatabase_Impl { *; }
# Our background worker is created by name.
-keep class app.sniff.WatchWorker { <init>(...); }
