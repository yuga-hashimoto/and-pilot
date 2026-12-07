package com.yugahashimoto.andpilot.runtime

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

class LocalRuntimeInstallerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun parseManifest_resolvesArm64AndX86_64Artifacts() {
        val manifestJson = """
            {
              "schemaVersion": 1,
              "runtimeVersion": "2026.11.21.1",
              "openCodeVersion": "1.19.6",
              "alpineVersion": "3.24.1",
              "port": 4097,
              "architectures": {
                "arm64-v8a": {
                  "alpineUrl": "https://example.com/alpine-aarch64.tar.gz",
                  "alpineSha256": "f55a90f69052c5bd6f92cb09a8f47065970830b194c917a006fb94028e721259",
                  "alpineSizeBytes": 3456789,
                  "openCodeUrl": "https://example.com/opencode-arm64.tar.gz",
                  "openCodeSha256": "45407388777dfc1894591c9727c169f202ad92c75757038950630a0fbb12ca97",
                  "openCodeSizeBytes": 12345678
                },
                "x86_64": {
                  "alpineUrl": "https://example.com/alpine-x86_64.tar.gz",
                  "alpineSha256": "41f73e3cf5fa919b8aa5ca6b30dc48f0da2720776d7423e2a7748211456fe081",
                  "openCodeUrl": "https://example.com/opencode-x64.tar.gz",
                  "openCodeSha256": "2a22da39d0b69681272f4daeb51316244eda5c3d606d9e507d61bbf5c1b868a2"
                }
              }
            }
        """.trimIndent()

        val manifest = RuntimeManifestParser.parse(manifestJson)

        assertEquals(1, manifest.schemaVersion)
        assertEquals("2026.11.21.1", manifest.runtimeVersion)
        assertEquals("1.19.6", manifest.openCodeVersion)
        assertEquals("3.24.1", manifest.alpineVersion)
        assertEquals(4097, manifest.port)

        val arm64 = manifest.resolveForAbi("arm64-v8a")
        assertEquals("https://example.com/alpine-aarch64.tar.gz", arm64.alpineUrl)
        assertEquals("f55a90f69052c5bd6f92cb09a8f47065970830b194c917a006fb94028e721259", arm64.alpineSha256)
        assertEquals(3456789L, arm64.alpineSizeBytes)
        assertEquals("https://example.com/opencode-arm64.tar.gz", arm64.openCodeUrl)
        assertEquals("45407388777dfc1894591c9727c169f202ad92c75757038950630a0fbb12ca97", arm64.openCodeSha256)
        assertEquals(12345678L, arm64.openCodeSizeBytes)

        val x86 = manifest.resolveForAbi("x86_64")
        assertEquals("https://example.com/alpine-x86_64.tar.gz", x86.alpineUrl)
        assertEquals("41f73e3cf5fa919b8aa5ca6b30dc48f0da2720776d7423e2a7748211456fe081", x86.alpineSha256)
        assertEquals(null, x86.alpineSizeBytes)
        assertEquals("https://example.com/opencode-x64.tar.gz", x86.openCodeUrl)
        assertEquals("2a22da39d0b69681272f4daeb51316244eda5c3d606d9e507d61bbf5c1b868a2", x86.openCodeSha256)
        assertEquals(null, x86.openCodeSizeBytes)
    }

    @Test(expected = IllegalArgumentException::class)
    fun parseManifest_unsupportedAbiThrows() {
        val manifestJson = """
            {
              "schemaVersion": 1,
              "runtimeVersion": "2026.11.21.1",
              "openCodeVersion": "1.19.6",
              "alpineVersion": "3.24.1",
              "port": 4097,
              "architectures": {
                "arm64-v8a": {
                  "alpineUrl": "https://example.com/alpine-aarch64.tar.gz",
                  "alpineSha256": "f55a90f69052c5bd6f92cb09a8f47065970830b194c917a006fb94028e721259",
                  "openCodeUrl": "https://example.com/opencode-arm64.tar.gz",
                  "openCodeSha256": "45407388777dfc1894591c9727c169f202ad92c75757038950630a0fbb12ca97"
                }
              }
            }
        """.trimIndent()

        RuntimeManifestParser.parse(manifestJson).resolveForAbi("armeabi-v7a")
    }

    @Test
    fun verifySha256_validAndTamperedFiles() {
        val sampleFile = tempFolder.newFile("sample.bin")
        val content = "andpilot-local-runtime-payload".toByteArray()
        sampleFile.writeBytes(content)

        val expectedSha = sha256Hex(content)
        assertTrue(LocalRuntimeInstaller.verifySha256(sampleFile, expectedSha))
        assertTrue(LocalRuntimeInstaller.verifySha256(sampleFile, expectedSha.uppercase()))

        // Tamper with a single byte
        sampleFile.writeBytes("andpilot-local-runtime-payloae".toByteArray())
        assertFalse(LocalRuntimeInstaller.verifySha256(sampleFile, expectedSha))
    }

    @Test
    fun install_tamperedDownloadIsRejectedAndDeleted() {
        val server = MockWebServer()
        server.start()
        try {
            val validPayload = createTarGz(mapOf("etc/alpine-release" to "3.24.1\n".toByteArray()))
            val tamperedPayload = "corrupted-bytes".toByteArray()
            val expectedSha = sha256Hex(validPayload)

            server.enqueue(MockResponse().setBody(Buffer().write(tamperedPayload)))

            val manifest = RuntimeManifest(
                schemaVersion = 1,
                runtimeVersion = "2026.11.21.1",
                openCodeVersion = "1.19.6",
                alpineVersion = "3.24.1",
                port = 4098,
                architectures = mapOf(
                    "arm64-v8a" to RuntimeArchitectureArtifacts(
                        abi = "arm64-v8a",
                        alpineUrl = server.url("/alpine.tar.gz").toString(),
                        alpineSha256 = expectedSha,
                        openCodeUrl = server.url("/opencode.tar.gz").toString(),
                        openCodeSha256 = expectedSha,
                    ),
                ),
            )

            val runtimeDir = tempFolder.newFolder("runtime-tampered")
            val installer = LocalRuntimeInstaller(OkHttpClient())

            val result = installer.install(manifest, "arm64-v8a", runtimeDir)

            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull() is SecurityException)
            assertFalse(installer.isInstalled(runtimeDir))

            val cacheFiles = File(runtimeDir, LocalRuntimeInstaller.CACHE_DIR_NAME).listFiles().orEmpty()
            assertTrue("Tampered cache files must be deleted", cacheFiles.isEmpty())
            assertFalse(File(runtimeDir, LocalRuntimeInstaller.STAGING_DIR_NAME).exists())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun extractTarGz_blocksParentTraversal() {
        val maliciousArchive = createTarGz(
            mapOf("../escaped.txt" to "pwned".toByteArray()),
        )
        val destination = tempFolder.newFolder("extract-parent-traversal")

        val thrown = runCatching {
            LocalRuntimeInstaller.extractTarGz(ByteArrayInputStream(maliciousArchive), destination)
        }.exceptionOrNull()

        assertTrue("Expected SecurityException for '../' traversal", thrown is SecurityException)
        assertFalse(File(destination.parentFile, "escaped.txt").exists())
    }

    @Test
    fun extractTarGz_blocksNestedDotDotTraversal() {
        val maliciousArchive = createTarGz(
            mapOf("usr/local/../../../escaped2.txt" to "pwned".toByteArray()),
        )
        val destination = tempFolder.newFolder("extract-nested-traversal")

        val thrown = runCatching {
            LocalRuntimeInstaller.extractTarGz(ByteArrayInputStream(maliciousArchive), destination)
        }.exceptionOrNull()

        assertTrue("Expected SecurityException for nested '..' traversal", thrown is SecurityException)
        assertFalse(File(destination.parentFile, "escaped2.txt").exists())
    }

    @Test
    fun extractTarGz_blocksAbsolutePathEntry() {
        val maliciousArchive = createTarGz(
            mapOf("/etc/evil.conf" to "pwned".toByteArray()),
        )
        val destination = tempFolder.newFolder("extract-abs-path")

        val thrown = runCatching {
            LocalRuntimeInstaller.extractTarGz(ByteArrayInputStream(maliciousArchive), destination)
        }.exceptionOrNull()

        assertTrue("Expected SecurityException for absolute path entry", thrown is SecurityException)
    }

    @Test
    fun extractTarGz_blocksHardLinkTraversal() {
        val baos = ByteArrayOutputStream()
        GzipCompressorOutputStream(baos).use { gzip ->
            TarArchiveOutputStream(gzip).use { tar ->
                val linkEntry = TarArchiveEntry("usr/bin/badlink", TarConstants.LF_LINK)
                linkEntry.linkName = "../../outside.txt"
                tar.putArchiveEntry(linkEntry)
                tar.closeArchiveEntry()
            }
        }
        val destination = tempFolder.newFolder("extract-hardlink-traversal")

        val thrown = runCatching {
            LocalRuntimeInstaller.extractTarGz(ByteArrayInputStream(baos.toByteArray()), destination)
        }.exceptionOrNull()

        assertTrue("Expected SecurityException for hardlink traversal", thrown is SecurityException)
    }

    @Test
    fun buildProotCommand_matchesExpectedArguments() {
        val prootBinary = File("/data/app/lib/arm64/libopencode_android_proot.so")
        val rootfsDir = File("/data/user/0/com.yugahashimoto.andpilot/files/opencode_runtime/environment/rootfs")
        val workspaceDir = File("/data/user/0/com.yugahashimoto.andpilot/files/opencode_workspace")

        val command = LocalRuntimeInstaller.buildProotCommand(
            prootBinary = prootBinary,
            rootfsDir = rootfsDir,
            workspaceDir = workspaceDir,
            port = 4098,
        )

        assertEquals(
            listOf(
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
                "127.0.0.1",
                "--port",
                "4098",
            ),
            command,
        )
    }

    @Test
    fun buildProotEnvironment_populatesAllRequiredVariables() {
        val nativeLibDir = File("/data/app/com.yugahashimoto.andpilot/lib/arm64")
        val prootTmpDir = File("/data/user/0/com.yugahashimoto.andpilot/files/opencode_runtime/proot-tmp")

        val env = LocalRuntimeInstaller.buildProotEnvironment(
            nativeLibraryDir = nativeLibDir,
            prootTmpDir = prootTmpDir,
            username = "andpilot",
            password = "secret-password",
            openCodeConfigPath = "/workspace/opencode.json",
            homeDir = "/workspace",
        )

        assertEquals(nativeLibDir.absolutePath, env["LD_LIBRARY_PATH"])
        assertEquals(File(nativeLibDir, "libopencode_android_proot_loader.so").absolutePath, env["PROOT_LOADER"])
        assertEquals(File(nativeLibDir, "libopencode_android_proot_loader32.so").absolutePath, env["PROOT_LOADER_32"])
        assertEquals(prootTmpDir.absolutePath, env["PROOT_TMP_DIR"])
        assertEquals("andpilot", env["OPENCODE_SERVER_USERNAME"])
        assertEquals("secret-password", env["OPENCODE_SERVER_PASSWORD"])
        assertEquals("/workspace/opencode.json", env["OPENCODE_CONFIG"])
        assertEquals("/workspace", env["HOME"])
    }

    @Test
    fun install_endToEndSuccessInstallsRootfsAndOpenCodeAtomically() {
        val server = MockWebServer()
        server.start()
        try {
            val alpineArchive = createTarGz(
                mapOf(
                    "etc/alpine-release" to "3.24.1\n".toByteArray(),
                    "bin/sh" to "#!/bin/sh\n".toByteArray(),
                ),
            )
            val openCodeArchive = createTarGz(
                mapOf(
                    "opencode" to "#!/bin/sh\necho opencode\n".toByteArray(),
                ),
            )

            server.enqueue(MockResponse().setBody(Buffer().write(alpineArchive)))
            server.enqueue(MockResponse().setBody(Buffer().write(openCodeArchive)))

            val manifest = RuntimeManifest(
                schemaVersion = 1,
                runtimeVersion = "2026.11.21.1",
                openCodeVersion = "1.19.6",
                alpineVersion = "3.24.1",
                port = 4098,
                architectures = mapOf(
                    "arm64-v8a" to RuntimeArchitectureArtifacts(
                        abi = "arm64-v8a",
                        alpineUrl = server.url("/alpine.tar.gz").toString(),
                        alpineSha256 = sha256Hex(alpineArchive),
                        alpineSizeBytes = alpineArchive.size.toLong(),
                        openCodeUrl = server.url("/opencode.tar.gz").toString(),
                        openCodeSha256 = sha256Hex(openCodeArchive),
                        openCodeSizeBytes = openCodeArchive.size.toLong(),
                    ),
                ),
            )

            val runtimeDir = tempFolder.newFolder("runtime-success")
            val installer = LocalRuntimeInstaller(OkHttpClient())
            assertFalse(installer.isInstalled(runtimeDir))

            val progressEvents = mutableListOf<Pair<String, Float>>()
            val result = installer.install(manifest, "arm64-v8a", runtimeDir) { stage, progress ->
                progressEvents += stage to progress
            }

            assertTrue("Expected install to succeed, got: ${result.exceptionOrNull()}", result.isSuccess)
            assertTrue(installer.isInstalled(runtimeDir))
            assertTrue(installer.isInstalled(runtimeDir, manifest))
            assertFalse(installer.isInstalled(runtimeDir, manifest.copy(runtimeVersion = "2026.12.01.1")))
            assertEquals(
                manifest.runtimeVersion,
                LocalRuntimeInstaller.versionMarkerFile(runtimeDir).readText().trim(),
            )
            assertFalse(File(runtimeDir, LocalRuntimeInstaller.STAGING_DIR_NAME).exists())

            val rootfs = result.getOrThrow()
            assertEquals(LocalRuntimeInstaller.rootfsDir(runtimeDir), rootfs)
            assertEquals("3.24.1\n", File(rootfs, "etc/alpine-release").readText())

            val openCodeBin = LocalRuntimeInstaller.openCodeBinaryFile(runtimeDir)
            assertTrue(openCodeBin.isFile)
            assertTrue(openCodeBin.canExecute())

            assertTrue(progressEvents.isNotEmpty())
            assertEquals(1.0f, progressEvents.last().second)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun extractTarGz_blocksSelfRecursiveSymlink() {
        val baos = ByteArrayOutputStream()
        GzipCompressorOutputStream(baos).use { gzip ->
            TarArchiveOutputStream(gzip).use { tar ->
                val dirEntry = TarArchiveEntry("dir/sub/")
                tar.putArchiveEntry(dirEntry)
                tar.closeArchiveEntry()

                val loopEntry = TarArchiveEntry("dir/sub/loop", TarConstants.LF_SYMLINK)
                loopEntry.linkName = ".."
                tar.putArchiveEntry(loopEntry)
                tar.closeArchiveEntry()
            }
        }
        val destination = tempFolder.newFolder("extract-self-recursive-symlink")

        val thrown = runCatching {
            LocalRuntimeInstaller.extractTarGz(ByteArrayInputStream(baos.toByteArray()), destination)
        }.exceptionOrNull()

        assertTrue("Expected SecurityException for self-recursive symlink", thrown is SecurityException)
    }

    @Test
    fun extractTarGz_blocksEscapingSymlink() {
        val baos = ByteArrayOutputStream()
        GzipCompressorOutputStream(baos).use { gzip ->
            TarArchiveOutputStream(gzip).use { tar ->
                val escapeEntry = TarArchiveEntry("usr/bin/escape", TarConstants.LF_SYMLINK)
                escapeEntry.linkName = "../../../../etc/passwd"
                tar.putArchiveEntry(escapeEntry)
                tar.closeArchiveEntry()
            }
        }
        val destination = tempFolder.newFolder("extract-escaping-symlink")

        val thrown = runCatching {
            LocalRuntimeInstaller.extractTarGz(ByteArrayInputStream(baos.toByteArray()), destination)
        }.exceptionOrNull()

        assertTrue("Expected SecurityException for escaping symlink", thrown is SecurityException)
    }

    @Test
    fun extractTarGz_resolvesForwardReferencedHardlink() {
        val baos = ByteArrayOutputStream()
        GzipCompressorOutputStream(baos).use { gzip ->
            TarArchiveOutputStream(gzip).use { tar ->
                // Hardlink appears BEFORE its target file in the tar stream
                val linkEntry = TarArchiveEntry("usr/bin/alias", TarConstants.LF_LINK)
                linkEntry.linkName = "usr/bin/original"
                tar.putArchiveEntry(linkEntry)
                tar.closeArchiveEntry()

                val fileBytes = "#!/bin/sh\necho hello\n".toByteArray()
                val fileEntry = TarArchiveEntry("usr/bin/original", true)
                fileEntry.size = fileBytes.size.toLong()
                fileEntry.mode = 0b111_101_101
                tar.putArchiveEntry(fileEntry)
                tar.write(fileBytes)
                tar.closeArchiveEntry()
            }
        }
        val destination = tempFolder.newFolder("extract-forward-hardlink")

        LocalRuntimeInstaller.extractTarGz(ByteArrayInputStream(baos.toByteArray()), destination)

        val aliasFile = File(destination, "usr/bin/alias")
        assertTrue(aliasFile.isFile)
        assertEquals("#!/bin/sh\necho hello\n", aliasFile.readText())
    }

    @Test
    fun generateOpenCodeJson_usesSafeShellWrapperCheckingPython() {
        val jsonText = LocalOpenCodeRuntimeConfig.generateOpenCodeJson("/workspace/scripts/andpilot-workflow-mcp.py")
        val root = org.json.JSONObject(jsonText)
        val cmd = root.getJSONObject("mcp")
            .getJSONObject("andpilot-workflow")
            .getJSONArray("command")
        assertEquals("/bin/sh", cmd.getString(0))
        assertEquals("-c", cmd.getString(1))
        assertTrue(cmd.getString(2).contains("command -v python3"))
        assertEquals("/workspace/scripts/andpilot-workflow-mcp.py", cmd.getString(4))
    }

    private fun createTarGz(entries: Map<String, ByteArray>): ByteArray {
        val baos = ByteArrayOutputStream()
        GzipCompressorOutputStream(baos).use { gzip ->
            TarArchiveOutputStream(gzip).use { tar ->
                tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                for ((name, bytes) in entries) {
                    val entry = TarArchiveEntry(name, true)
                    entry.size = bytes.size.toLong()
                    entry.mode = 0b111_101_101 // 0755
                    tar.putArchiveEntry(entry)
                    tar.write(bytes)
                    tar.closeArchiveEntry()
                }
            }
        }
        return baos.toByteArray()
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}
