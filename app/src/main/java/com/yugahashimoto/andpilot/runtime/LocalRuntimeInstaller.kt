package com.yugahashimoto.andpilot.runtime

import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class LocalRuntimeInstaller(
    private val httpClient: OkHttpClient = defaultHttpClient(),
) {

    fun isInstalled(runtimeDir: File): Boolean {
        val openCodeBin = openCodeBinaryFile(runtimeDir)
        return openCodeBin.isFile
    }

    fun isInstalled(runtimeDir: File, manifest: RuntimeManifest): Boolean {
        if (!isInstalled(runtimeDir)) return false
        val marker = versionMarkerFile(runtimeDir)
        if (!marker.isFile) return false
        return runCatching { marker.readText().trim() == manifest.runtimeVersion }.getOrDefault(false)
    }

    fun install(
        manifest: RuntimeManifest,
        abi: String,
        runtimeDir: File,
        onProgress: (stage: String, progress: Float) -> Unit = { _, _ -> },
    ): Result<File> {
        val stagingDir = File(runtimeDir, STAGING_DIR_NAME)
        val activeDir = File(runtimeDir, ENVIRONMENT_DIR_NAME)
        val previousDir = File(runtimeDir, PREVIOUS_DIR_NAME)

        return runCatching {
            val artifacts = manifest.resolveForAbi(abi)
            runtimeDir.mkdirs()

            val cacheDir = File(runtimeDir, CACHE_DIR_NAME).apply { mkdirs() }
            deleteTreeWithoutFollowingLinks(stagingDir)
            stagingDir.mkdirs()

            onProgress("Downloading Alpine minirootfs", 0.05f)
            val alpineArchive = File(cacheDir, "alpine-${manifest.alpineVersion}-$abi.tar.gz")
            downloadAndVerify(
                url = artifacts.alpineUrl,
                destination = alpineArchive,
                expectedSha256 = artifacts.alpineSha256,
                expectedSizeBytes = artifacts.alpineSizeBytes,
                stage = "Downloading Alpine minirootfs",
                startProgress = 0.05f,
                endProgress = 0.35f,
                onProgress = onProgress,
            )

            onProgress("Downloading OpenCode binary", 0.35f)
            val openCodeFileName = if (artifacts.openCodeUrl.endsWith(".tar.gz") || artifacts.openCodeUrl.endsWith(".tgz")) {
                "opencode-${manifest.openCodeVersion}-$abi.tar.gz"
            } else {
                "opencode-${manifest.openCodeVersion}-$abi.bin"
            }
            val openCodeArtifact = File(cacheDir, openCodeFileName)
            downloadAndVerify(
                url = artifacts.openCodeUrl,
                destination = openCodeArtifact,
                expectedSha256 = artifacts.openCodeSha256,
                expectedSizeBytes = artifacts.openCodeSizeBytes,
                stage = "Downloading OpenCode binary",
                startProgress = 0.35f,
                endProgress = 0.70f,
                onProgress = onProgress,
            )

            val stagingRootfs = File(stagingDir, ROOTFS_DIR_NAME).apply { mkdirs() }
            onProgress("Extracting Alpine rootfs", 0.75f)
            alpineArchive.inputStream().use { input ->
                extractTarGz(input, stagingRootfs)
            }

            onProgress("Installing OpenCode binary", 0.85f)
            installOpenCodeBinary(
                artifact = openCodeArtifact,
                stagingDir = stagingDir,
                stagingRootfs = stagingRootfs,
            )

            File(stagingDir, VERSION_MARKER_FILE_NAME).writeText(manifest.runtimeVersion)

            onProgress("Activating runtime", 0.95f)
            switchDirectoryAtomically(
                stagingDir = stagingDir,
                activeDir = activeDir,
                previousDir = previousDir,
            )

            onProgress("Runtime ready", 1.0f)
            rootfsDir(runtimeDir)
        }.onFailure {
            deleteTreeWithoutFollowingLinks(stagingDir)
        }
    }

    private fun downloadAndVerify(
        url: String,
        destination: File,
        expectedSha256: String,
        expectedSizeBytes: Long?,
        stage: String,
        startProgress: Float,
        endProgress: Float,
        onProgress: (stage: String, progress: Float) -> Unit,
    ) {
        if (destination.isFile) {
            val sizeOk = expectedSizeBytes == null || destination.length() == expectedSizeBytes
            if (sizeOk && verifySha256(destination, expectedSha256)) {
                onProgress(stage, endProgress)
                return
            }
            destination.delete()
        }

        val tempFile = File(destination.parentFile, "${destination.name}.part")
        tempFile.delete()

        val request = Request.Builder().url(url).get().build()
        try {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("Failed to download $url (HTTP ${response.code})")
                }
                val body = response.body ?: throw IOException("Empty response body for $url")
                val totalBytes = body.contentLength().takeIf { it > 0L } ?: expectedSizeBytes ?: -1L

                body.byteStream().use { input ->
                    tempFile.outputStream().buffered().use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        var downloaded = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            if (totalBytes > 0L) {
                                val fraction = (downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                                val mapped = startProgress + (endProgress - startProgress) * fraction
                                onProgress(stage, mapped)
                            }
                        }
                    }
                }
            }

            if (expectedSizeBytes != null && tempFile.length() != expectedSizeBytes) {
                tempFile.delete()
                throw IOException(
                    "File size mismatch for ${destination.name}: expected $expectedSizeBytes bytes, got ${tempFile.length()}",
                )
            }

            if (!verifySha256(tempFile, expectedSha256)) {
                val actual = computeSha256(tempFile)
                tempFile.delete()
                destination.delete()
                throw SecurityException(
                    "SHA-256 verification failed for ${destination.name}: expected $expectedSha256, got $actual",
                )
            }

            moveFileAtomically(tempFile, destination)
            onProgress(stage, endProgress)
        } catch (error: Throwable) {
            tempFile.delete()
            if (destination.isFile && !verifySha256(destination, expectedSha256)) {
                destination.delete()
            }
            throw error
        }
    }

    private fun installOpenCodeBinary(
        artifact: File,
        stagingDir: File,
        stagingRootfs: File,
    ): File {
        val targetBinary = File(stagingRootfs, OPENCODE_RELATIVE_PATH)
        targetBinary.parentFile?.mkdirs()

        if (isGzipFile(artifact)) {
            val extractDir = File(stagingDir, "opencode-extract").apply { mkdirs() }
            try {
                artifact.inputStream().use { input ->
                    extractTarGz(input, extractDir)
                }
                val extracted = extractDir.walkTopDown()
                    .firstOrNull { it.isFile && it.name == "opencode" }
                    ?: throw IOException("OpenCode archive did not contain an 'opencode' binary")
                extracted.copyTo(targetBinary, overwrite = true)
            } finally {
                deleteTreeWithoutFollowingLinks(extractDir)
            }
        } else {
            artifact.copyTo(targetBinary, overwrite = true)
        }

        targetBinary.setReadable(true, false)
        targetBinary.setWritable(true, true)
        if (!targetBinary.setExecutable(true, false) && !targetBinary.canExecute()) {
            throw IOException("Failed to mark OpenCode binary executable: ${targetBinary.absolutePath}")
        }
        return targetBinary
    }

    companion object {
        const val CACHE_DIR_NAME: String = "cache"
        const val ENVIRONMENT_DIR_NAME: String = "environment"
        const val STAGING_DIR_NAME: String = "environment.staging"
        const val PREVIOUS_DIR_NAME: String = "environment.previous"
        const val ROOTFS_DIR_NAME: String = "rootfs"
        const val VERSION_MARKER_FILE_NAME: String = ".runtime-version"
        const val OPENCODE_RELATIVE_PATH: String = "usr/local/bin/opencode"
        const val PROOT_LOADER_LIB_NAME: String = "libopencode_android_proot_loader.so"
        const val PROOT_LOADER_32_LIB_NAME: String = "libopencode_android_proot_loader32.so"

        fun rootfsDir(runtimeDir: File): File {
            return File(File(runtimeDir, ENVIRONMENT_DIR_NAME), ROOTFS_DIR_NAME)
        }

        fun versionMarkerFile(runtimeDir: File): File {
            return File(File(runtimeDir, ENVIRONMENT_DIR_NAME), VERSION_MARKER_FILE_NAME)
        }

        fun openCodeBinaryFile(runtimeDir: File): File {
            return File(rootfsDir(runtimeDir), OPENCODE_RELATIVE_PATH)
        }

        fun buildProotCommand(
            prootBinary: File,
            rootfsDir: File,
            workspaceDir: File,
            port: Int = LocalOpenCodeRuntimeConfig.DEFAULT_PORT,
            hostname: String = LocalOpenCodeRuntimeConfig.DEFAULT_HOST,
        ): List<String> {
            return listOf(
                prootBinary.absolutePath,
                "--kill-on-exit",
                "--link2symlink",
                "-0",
                "-r",
                rootfsDir.absolutePath,
                "-b",
                "/dev",
                "-b",
                "/proc",
                "-b",
                "/sys",
                "-b",
                "/system",
                "-b",
                "${workspaceDir.absolutePath}:/workspace",
                "-w",
                "/workspace",
                "/usr/local/bin/opencode",
                "serve",
                "--hostname",
                hostname,
                "--port",
                port.toString(),
            )
        }

        fun buildProotEnvironment(
            nativeLibraryDir: File,
            prootTmpDir: File,
            username: String = LocalOpenCodeRuntimeConfig.DEFAULT_USERNAME,
            password: String,
            openCodeConfigPath: String = "/workspace/opencode.json",
            homeDir: String = "/workspace",
        ): Map<String, String> {
            return mapOf(
                "LD_LIBRARY_PATH" to nativeLibraryDir.absolutePath,
                "PROOT_LOADER" to File(nativeLibraryDir, PROOT_LOADER_LIB_NAME).absolutePath,
                "PROOT_LOADER_32" to File(nativeLibraryDir, PROOT_LOADER_32_LIB_NAME).absolutePath,
                "PROOT_TMP_DIR" to prootTmpDir.absolutePath,
                "OPENCODE_SERVER_USERNAME" to username,
                "OPENCODE_SERVER_PASSWORD" to password,
                "OPENCODE_CONFIG" to openCodeConfigPath,
                "HOME" to homeDir,
            )
        }

        fun computeSha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        fun verifySha256(file: File, expectedSha256: String): Boolean {
            if (!file.isFile) return false
            val actual = computeSha256(file)
            return actual.equals(expectedSha256.trim(), ignoreCase = true)
        }

        fun extractTarGz(input: InputStream, destinationDir: File) {
            destinationDir.mkdirs()
            val canonicalRoot = destinationDir.canonicalFile
            val pendingSymlinks = mutableListOf<Pair<File, String>>()
            val pendingHardlinks = mutableListOf<Pair<File, String>>()

            GzipCompressorInputStream(BufferedInputStream(input)).use { gzip ->
                TarArchiveInputStream(gzip).use { tar ->
                    var entry = tar.nextEntry
                    while (entry != null) {
                        val target = resolveSafeArchiveTarget(canonicalRoot, entry.name)
                        when {
                            entry.isDirectory -> {
                                target.mkdirs()
                            }
                            entry.isSymbolicLink -> {
                                target.parentFile?.mkdirs()
                                target.delete()
                                pendingSymlinks += target to entry.linkName
                            }
                            entry.isLink -> {
                                resolveSafeArchiveTarget(canonicalRoot, entry.linkName)
                                target.parentFile?.mkdirs()
                                target.delete()
                                pendingHardlinks += target to entry.linkName
                            }
                            entry.isFile -> {
                                target.parentFile?.mkdirs()
                                target.outputStream().buffered().use { output ->
                                    tar.copyTo(output)
                                }
                                target.setReadable(true, false)
                                target.setWritable(true, true)
                                if ((entry.mode and 0b001_001_001) != 0) {
                                    target.setExecutable(true, false)
                                }
                            }
                        }
                        entry = tar.nextEntry
                    }
                }
            }

            materializeHardlinks(canonicalRoot, pendingHardlinks)
            materializeSymlinks(canonicalRoot, pendingSymlinks)
        }

        private fun materializeHardlinks(
            canonicalRoot: File,
            pendingHardlinks: List<Pair<File, String>>,
        ) {
            for ((target, linkName) in pendingHardlinks) {
                val source = resolveSafeArchiveTarget(canonicalRoot, linkName)
                if (!source.exists()) {
                    throw IOException("Hardlink target does not exist in archive: $linkName")
                }
                target.parentFile?.mkdirs()
                target.delete()
                runCatching {
                    Files.createLink(target.toPath(), source.toPath())
                }.onFailure {
                    source.inputStream().buffered().use { src ->
                        target.outputStream().buffered().use { dst -> src.copyTo(dst) }
                    }
                    target.setExecutable(source.canExecute(), false)
                }
            }
        }

        private fun resolveSafeArchiveTarget(canonicalRoot: File, entryName: String): File {
            val normalized = entryName.replace('\\', '/')
            if (normalized.startsWith("/")) {
                throw SecurityException("Absolute path is not allowed in archive entry: $entryName")
            }
            val segments = normalized.split('/')
            if (segments.any { it == ".." }) {
                throw SecurityException("Path traversal ('..') detected in archive entry: $entryName")
            }
            val resolved = File(canonicalRoot, normalized).canonicalFile
            val rootPath = canonicalRoot.path
            val insideRoot = resolved.path == rootPath || resolved.path.startsWith(rootPath + File.separator)
            if (!insideRoot) {
                throw SecurityException("Archive entry escapes destination directory: $entryName")
            }
            return resolved
        }

        private fun materializeSymlinks(
            canonicalRoot: File,
            pendingSymlinks: MutableList<Pair<File, String>>,
        ) {
            val rootPath = canonicalRoot.canonicalPath
            pendingSymlinks.sortByDescending { (target, _) -> target.path.count { it == File.separatorChar } }
            repeat(pendingSymlinks.size + 1) {
                var resolvedCount = 0
                pendingSymlinks.toList().forEach { (target, linkName) ->
                    if (target.exists()) return@forEach
                    val source = (
                        if (linkName.startsWith("/")) {
                            File(canonicalRoot, linkName.removePrefix("/"))
                        } else {
                            File(target.parentFile, linkName)
                        }
                    ).canonicalFile
                    val sourcePath = source.canonicalPath
                    val insideRoot = sourcePath == rootPath || sourcePath.startsWith(rootPath + File.separator)
                    if (!insideRoot) {
                        throw SecurityException("Symlink escapes destination directory: ${target.name} -> $linkName")
                    }

                    val targetPath = target.canonicalPath
                    if (targetPath == sourcePath || targetPath.startsWith(sourcePath + File.separator)) {
                        throw SecurityException("Self-recursive symlink detected: ${target.name} -> $linkName")
                    }

                    when {
                        source.isFile -> {
                            target.parentFile?.mkdirs()
                            source.copyTo(target, overwrite = true)
                            target.setExecutable(source.canExecute(), false)
                            resolvedCount++
                        }
                        source.isDirectory -> {
                            source.copyRecursively(target, overwrite = true)
                            source.walkTopDown().forEach { file ->
                                val copied = File(target, file.relativeTo(source).path)
                                if (file.isFile && copied.isFile) {
                                    copied.setExecutable(file.canExecute(), false)
                                }
                            }
                            resolvedCount++
                        }
                    }
                }
                pendingSymlinks.removeAll { it.first.exists() }
                if (resolvedCount == 0) return
            }
        }

        private fun isGzipFile(file: File): Boolean {
            if (!file.isFile || file.length() < 2L) return false
            file.inputStream().use { input ->
                val b0 = input.read()
                val b1 = input.read()
                return b0 == 0x1f && b1 == 0x8b
            }
        }

        private fun moveFileAtomically(source: File, destination: File) {
            destination.parentFile?.mkdirs()
            try {
                Files.move(
                    source.toPath(),
                    destination.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    source.toPath(),
                    destination.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
        }

        private fun switchDirectoryAtomically(
            stagingDir: File,
            activeDir: File,
            previousDir: File,
        ) {
            deleteTreeWithoutFollowingLinks(previousDir)
            var movedActiveToPrevious = false
            try {
                if (activeDir.exists()) {
                    moveDirectory(activeDir, previousDir)
                    movedActiveToPrevious = true
                }
                moveDirectory(stagingDir, activeDir)
                deleteTreeWithoutFollowingLinks(previousDir)
            } catch (error: Throwable) {
                if (movedActiveToPrevious && !activeDir.exists() && previousDir.exists()) {
                    runCatching { moveDirectory(previousDir, activeDir) }
                }
                throw error
            }
        }

        private fun moveDirectory(source: File, destination: File) {
            try {
                Files.move(source.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                if (!source.renameTo(destination)) {
                    Files.move(source.toPath(), destination.toPath())
                }
            }
        }

        private fun deleteTreeWithoutFollowingLinks(target: File) {
            if (!target.exists() && !Files.isSymbolicLink(target.toPath())) return
            if (Files.isSymbolicLink(target.toPath())) {
                Files.deleteIfExists(target.toPath())
                return
            }
            if (target.isDirectory) {
                target.listFiles()?.forEach { child ->
                    deleteTreeWithoutFollowingLinks(child)
                }
            }
            Files.deleteIfExists(target.toPath())
        }

        private fun defaultHttpClient(): OkHttpClient {
            return OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
        }
    }
}
