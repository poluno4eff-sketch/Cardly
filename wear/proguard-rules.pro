# Сервисы из AndroidManifest.xml сохраняются правилами AAPT2 автоматически,
# а библиотеки androidx.wear.tiles и androidx.wear.protolayout поставляют собственные
# consumer-правила R8 для используемых protobuf-сообщений без раздувания APK.
-dontwarn com.google.errorprone.annotations.**
