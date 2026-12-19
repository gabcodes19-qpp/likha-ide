package dev.likha.core.builder

import android.content.Context
import com.android.apksig.ApkSigner
import dev.likha.core.workspace.Project
import dev.likha.core.workspace.ProjectRepository
import dev.likha.core.workspace.WorkspaceException
import dev.likha.core.workspace.WorkspacePaths
import dev.likha.core.workspace.WorkspaceStore
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * On-device APK builder. Clones the bundled Likha Runner host APK, swaps its
 * `assets/likha/project.zip` + `project.json` payload for the selected workspace project, then
 * re-signs the result with apksig and the bundled community keystore. No SDK, aapt2 or external
 * tooling is needed on the device.
 */
class ApkBuilder(private val context: Context) {

    data class BuildResult(
        val apkFile: File,
        val workspacePath: String?,
        val sizeBytes: Long,
        /** Application id of the installed APK (the bundled runner host). */
        val packageName: String,
        /** Package name recorded in project.json for future native builds/export. */
        val projectPackageName: String,
        val versionName: String,
        val fileCount: Int,
        val durationMs: Long,
        val signedWith: String,
    )

    companion object {
        const val HOST_PACKAGE = "dev.likha.runner"
        const val RUNNER_ASSET = "runner/likha-runner.apk"
        const val KEYSTORE_ASSET = "keystore/likha-community.p12"
        const val KEY_ALIAS = "likha"
        const val KEYSTORE_PASSWORD = "likha-community"
        const val PROJECT_ZIP_ENTRY = "assets/likha/project.zip"
        const val PROJECT_META_ENTRY = "assets/likha/project.json"
        const val MAX_PROJECT_BYTES = 80L * 1024L * 1024L
        const val MAX_FILES = 4000
        private const val MAX_ENTRY_BYTES = 96L * 1024L * 1024L
    }

    fun build(
        store: WorkspaceStore,
        project: Project,
        onProgress: (String) -> Unit = {},
    ): BuildResult {
        val started = System.currentTimeMillis()
        val projectId = WorkspacePaths.normalize(project.id)
        if (projectId.isEmpty() || projectId.contains('/')) {
            throw WorkspaceException("Invalid project id: ${project.id}")
        }
        if (!store.exists(projectId)) throw WorkspaceException("Project not found: $projectId")
        val entry = WorkspacePaths.normalize(project.entry).ifEmpty { "main.lua" }

        onProgress("Kinokolekta ang mga file ng proyekto…")
        // Build the inner project zip: paths relative to the project folder.
        val entries = store.listRecursive(projectId)
            .filter { !it.isDirectory && !it.path.startsWith("$projectId/build/") }
        if (entries.isEmpty()) throw WorkspaceException("The project has no files to package")
        if (entries.size > MAX_FILES) throw WorkspaceException("Project has too many files (max $MAX_FILES)")
        val projectZip = ByteArrayOutputStream()
        var payloadBytes = 0L
        var fileCount = 0
        ZipOutputStream(projectZip).use { zos ->
            for (item in entries) {
                val relative = item.path.removePrefix("$projectId/")
                if (relative.isEmpty()) continue
                val data = store.readBytes(item.path)
                payloadBytes += data.size
                if (payloadBytes > MAX_PROJECT_BYTES) throw WorkspaceException("Project is larger than 80 MB")
                zos.putNextEntry(ZipEntry(relative))
                zos.write(data)
                zos.closeEntry()
                fileCount++
            }
        }
        val meta = JSONObject()
            .put("schema", 1)
            .put("id", projectId)
            .put("name", project.name)
            .put("package", project.packageName)
            .put("version", project.version)
            .put("entry", entry)
            .put("template", project.template)
            .put("builtAt", System.currentTimeMillis())
            .put("builder", "Likha on-device ApkBuilder 1.0")

        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val cacheDir = File(context.cacheDir, "apk").also { it.mkdirs() }
        val signedApk = File(cacheDir, "${projectId}-${stamp}.apk")
        val workDir = File(context.cacheDir, "builder-work").also { it.mkdirs() }
        val runnerCopy = File(workDir, "runner-$stamp.apk")
        val unsignedApk = File(workDir, "unsigned-$stamp.apk")
        val finalTmp = File(workDir, "signed-$stamp.apk")

        try {
            onProgress("Kinokopya ang runner host APK…")
            val assetStream = try {
                context.assets.open(RUNNER_ASSET)
            } catch (e: IOException) {
                throw WorkspaceException("Bundled runner APK is missing from the app assets", e)
            }
            assetStream.use { input -> FileOutputStream(runnerCopy).use { output -> input.copyTo(output) } }

            onProgress("Isinasama ang proyekto sa APK…")
            cloneAndInject(
                runnerFile = runnerCopy,
                outputFile = unsignedApk,
                projectZip = projectZip.toByteArray(),
                projectMeta = meta.toString().toByteArray(Charsets.UTF_8),
            )

            onProgress("Pinipirmahan gamit ang community keystore…")
            sign(unsignedApk, finalTmp)
            if (!finalTmp.renameTo(signedApk)) {
                finalTmp.copyTo(signedApk, overwrite = true)
                finalTmp.delete()
            }

            onProgress("Sine-save sa workspace…")
            val workspacePath = "build/${projectId}-${stamp}.apk"
            var savedPath: String? = null
            runCatching {
                store.writeBytes(workspacePath, signedApk.readBytes())
                savedPath = workspacePath
            }

            return BuildResult(
                apkFile = signedApk,
                workspacePath = savedPath,
                sizeBytes = signedApk.length(),
                packageName = HOST_PACKAGE,
                projectPackageName = project.packageName,
                versionName = project.version,
                fileCount = fileCount,
                durationMs = System.currentTimeMillis() - started,
                signedWith = "Likha community key (v1+v2+v3)",
            )
        } catch (e: WorkspaceException) {
            throw e
        } catch (t: Throwable) {
            throw WorkspaceException("APK build failed: ${t.message ?: t.javaClass.simpleName}", t)
        } finally {
            runCatching { runnerCopy.delete() }
            runCatching { unsignedApk.delete() }
            runCatching { finalTmp.delete() }
        }
    }

    private fun cloneAndInject(runnerFile: File, outputFile: File, projectZip: ByteArray, projectMeta: ByteArray) {
        ZipInputStream(FileInputStream(runnerFile).buffered()).use { zis ->
            ZipOutputStream(FileOutputStream(outputFile).buffered()).use { zos ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val name = entry.name
                    val skip = entry.isDirectory ||
                        name == PROJECT_ZIP_ENTRY ||
                        name == PROJECT_META_ENTRY ||
                        name == "META-INF/MANIFEST.MF" ||
                        (name.startsWith("META-INF/") && (name.endsWith(".SF") || name.endsWith(".RSA") || name.endsWith(".DSA") || name.endsWith(".EC")))
                    if (!skip) {
                        zos.putNextEntry(ZipEntry(name))
                        copyLimited(zis, zos, name)
                        zos.closeEntry()
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
                for ((entryName, data) in listOf(PROJECT_ZIP_ENTRY to projectZip, PROJECT_META_ENTRY to projectMeta)) {
                    val ze = ZipEntry(entryName)
                    ze.time = 315532800000L // deterministic timestamp for reproducible payload entries
                    zos.putNextEntry(ze)
                    zos.write(data)
                    zos.closeEntry()
                }
            }
        }
    }

    private fun copyLimited(zis: ZipInputStream, zos: ZipOutputStream, name: String) {
        val buffer = ByteArray(32 * 1024)
        var total = 0L
        while (true) {
            val read = zis.read(buffer)
            if (read <= 0) break
            total += read
            if (total > MAX_ENTRY_BYTES) throw WorkspaceException("Runner entry too large: $name")
            zos.write(buffer, 0, read)
        }
    }

    private fun sign(unsignedApk: File, outputApk: File) {
        val keyStore = KeyStore.getInstance("PKCS12")
        val ksStream = try {
            context.assets.open(KEYSTORE_ASSET)
        } catch (e: IOException) {
            throw WorkspaceException("Bundled community keystore is missing", e)
        }
        ksStream.use { keyStore.load(it, KEYSTORE_PASSWORD.toCharArray()) }
        val key = keyStore.getKey(KEY_ALIAS, KEYSTORE_PASSWORD.toCharArray()) as? PrivateKey
            ?: throw WorkspaceException("Community keystore has no signing key")
        val certificate = keyStore.getCertificate(KEY_ALIAS) as? X509Certificate
            ?: throw WorkspaceException("Community keystore has no certificate")
        val signerConfig = ApkSigner.SignerConfig.Builder("LIKHA", key, listOf(certificate)).build()
        val apkSigner = ApkSigner.Builder(listOf(signerConfig))
            .setInputApk(unsignedApk)
            .setOutputApk(outputApk)
            .setV1SigningEnabled(true)
            .setV2SigningEnabled(true)
            .setV3SigningEnabled(true)
            .setMinSdkVersion(24)
            .build()
        apkSigner.sign()
    }
}

/** Names used inside the runner APK payload. */
object BundleNames {
    const val META_DIR = "likha"
    const val PROJECT_ZIP = "project.zip"
    const val PROJECT_META = "project.json"
}

/** Convenience wrapper so the app can build straight from a [ProjectRepository]. */
fun ApkBuilder.buildProject(
    store: WorkspaceStore,
    repository: ProjectRepository,
    projectId: String,
    onProgress: (String) -> Unit = {},
): ApkBuilder.BuildResult {
    val project = repository.read(projectId) ?: throw WorkspaceException("Project not found: $projectId")
    return build(store, project, onProgress)
}
