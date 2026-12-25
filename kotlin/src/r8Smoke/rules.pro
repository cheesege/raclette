# 只保留冒煙測試的進入點，其他（含 Raclette）都允許改名、搬移，模擬 App 開 minify 的情況
-keep class io.github.cheesege.raclette.smoke.SmokeMainKt { public static void main(java.lang.String[]); }
-repackageclasses ''
-dontwarn kotlinx.serialization.**
-dontwarn kotlin.**
-dontwarn org.jetbrains.annotations.**
