package io.github.cheesege.raclette

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import java.io.File

/** ./gradlew dumpSamples [-Pout=路徑]：參數是輸出檔，接著是要跑的根目錄（相對於 repo） */
fun main(args: Array<String>) {
    val out = File(args[0])
    val result = buildJsonObject {
        for (root in args.drop(1)) put(root, Samples.dump(File(root)))
    }
    out.absoluteFile.parentFile.mkdirs()
    out.writeText(Json { prettyPrint = true }.encodeToString(kotlinx.serialization.json.JsonObject.serializer(), result) + "\n")
    println("${out.path}：${result.values.sumOf { (it as kotlinx.serialization.json.JsonArray).size }} 個樣本")
}
