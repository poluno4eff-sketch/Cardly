# Tesseract и Leptonica обращаются к полям Java-классов из нативного кода — их нельзя переименовывать.
-keep class com.googlecode.tesseract.android.** { *; }
-keep class com.googlecode.leptonica.android.** { *; }

# WorkManager повторно создаёт задачу по имени класса после обновления.
-keep class ru.cardly.mobile.data.BackupWorker { public <init>(...); }
