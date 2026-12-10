import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

val assetDir = extra["ASSET_DIR"] as String
val modelFile = file("$assetDir/hand_landmarker.task")
val modelUrl = "https://huggingface.co/litert-community/MediaPipe-HandLandmarker-Full/resolve/main/hand_landmarker.task"
val expectedSha256 = "fbc2a30080c3c557093b5ddfc334698132eb341044ccee322ccf8bcf3607cde1"

fun File.sha256Hex(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    inputStream().use { input ->
        val buffer = ByteArray(8192)
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

val downloadHandLandmarkerModel = tasks.register("downloadHandLandmarkerModel") {
    outputs.file(modelFile)
    doLast {
        if (!modelFile.exists() || modelFile.length() == 0L) {
            modelFile.parentFile?.mkdirs()
            val temporaryFile = file("$assetDir/hand_landmarker.task.tmp")
            try {
                URI(modelUrl).toURL().openStream().use { input ->
                    Files.copy(input, temporaryFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
                val actualSha256 = temporaryFile.sha256Hex()
                if (actualSha256 != expectedSha256) {
                    throw GradleException("Hand Landmarker model checksum mismatch: $actualSha256")
                }
                Files.move(
                    temporaryFile.toPath(),
                    modelFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING
                )
            } finally {
                temporaryFile.delete()
            }
        }
    }
}

tasks.named("preBuild") {
    dependsOn(downloadHandLandmarkerModel)
}
