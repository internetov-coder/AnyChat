package com.anychat.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.system.Os
import android.system.OsConstants
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.URL
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPInputStream
import javax.net.ssl.HttpsURLConnection
import kotlin.concurrent.thread

internal class LinuxEnvironment(private val context: Context) {
    private val executor = Executors.newSingleThreadExecutor()
    private val busy = AtomicBoolean()
    private val handler = Handler(Looper.getMainLooper())
    private val base = File(context.filesDir, "linux")
    private val root = File(base, "alpine")
    private val installed get() = File(base, "alpine.ready").isFile && root.isDirectory
    private val native = File(context.applicationInfo.nativeLibraryDir)
    private val proot = File(native, "libproot.so")
    private val loader = File(native, "libproot-loader.so")

    fun handle(call: MethodCall, result: MethodChannel.Result) {
        if (call.method !in setOf(
                "probe", "checkRoot", "status", "info", "install", "reinstall", "remove",
                "package", "describeShell", "runShell", "runRootShell",
            )
        ) {
            result.notImplemented()
            return
        }
        val distro = call.argument<String>("distro")
        if (distro != null && distro != "alpine") {
            result.error("distro", null, null)
            return
        }
        val backend = call.argument<String>("backend") ?: "proot"
        if (backend != "proot" && backend != "chroot") {
            result.error("backend", null, null)
            return
        }
        val argument = call.argument<String>("package").orEmpty()
        if (call.method == "describeShell") {
            result.success(if (argument.isEmpty()) null else listOf("/bin/sh", "-c", argument))
            return
        }
        if (!busy.compareAndSet(false, true)) {
            result.error("busy", null, null)
            return
        }
        try {
            executor.execute {
                try {
                    val outcome = when (call.method) {
                        "probe" -> if (backend == "chroot") checkRoot() else probe()
                        "checkRoot" -> checkRoot()
                        "status" -> {
                            restorePreviousRoot()
                            CommandResult(if (installed) 0 else 1)
                        }
                        "info" -> {
                            restorePreviousRoot()
                            if (installed) CommandResult(0, sizeBytes = installedSize()) else CommandResult(1)
                        }
                        "install" -> install(backend, replace = false)
                        "reinstall" -> install(backend, replace = true)
                        "remove" -> remove()
                        "package" -> {
                            require(packageName.matches(argument)) { "Invalid package name" }
                            if (backend == "chroot") {
                                runChroot(
                                    root,
                                    "/sbin/apk add --no-cache $argument",
                                    timeout = 180,
                                )
                            } else {
                                guest(listOf("/sbin/apk", "add", "--no-cache", argument), 180)
                            }
                        }
                        "runShell" -> {
                            if (argument.isBlank()) {
                                CommandResult(2, stderr = "Command is empty")
                            } else if (backend == "chroot") {
                                runChroot(
                                    root,
                                    argument,
                                    timeout = shellTimeoutSeconds,
                                    outputLimit = shellOutputLimit,
                                )
                            } else {
                                guest(
                                    listOf("/bin/sh", "-c", argument),
                                    timeout = shellTimeoutSeconds,
                                    outputLimit = shellOutputLimit,
                                )
                            }
                        }
                        "runRootShell" -> {
                            if (argument.isBlank()) {
                                CommandResult(2, stderr = "Command is empty")
                            } else {
                                runHost(
                                    listOf(suExecutable(), "-c", argument),
                                    timeout = rootShellTimeoutSeconds,
                                    outputLimit = rootShellOutputLimit,
                                )
                            }
                        }
                        else -> error("Unknown action")
                    }
                    handler.post {
                        busy.set(false)
                        result.success(outcome.toMap())
                    }
                } catch (exception: Exception) {
                    val message = exception.message.orEmpty().take(2048)
                    handler.post {
                        busy.set(false)
                        result.error("linux_environment", message, null)
                    }
                }
            }
        } catch (_: RejectedExecutionException) {
            busy.set(false)
            result.error("linux_environment", null, null)
        }
    }

    private fun checkRoot(): CommandResult {
        val su = findSu()
            ?: return CommandResult(1, stderr = "su is not available on this device")
        val result = runHost(listOf(su.path, "-c", "id"), 12, 4096)
        return if (result.exitCode == 0 && result.stdout.contains("uid=0")) {
            CommandResult(0, stdout = result.stdout)
        } else {
            CommandResult(
                1,
                stdout = result.stdout,
                stderr = result.stderr.ifBlank { "Root access was not granted" },
                timedOut = result.timedOut,
            )
        }
    }

    private fun findSu(): File? =
        suPaths.firstOrNull { path -> File(path).let { it.isFile && it.canExecute() } }?.let(::File)

    private fun suExecutable(): String = findSu()?.path ?: "su"

    private fun probe(): CommandResult =
        run(listOf("-r", "/", "/system/bin/true"), 12)

    private val backup get() = File(base, "alpine.previous")

    private fun restorePreviousRoot() {
        if (!root.exists() && backup.isDirectory && File(base, "alpine.ready").isFile) {
            Os.rename(backup.path, root.path)
        }
    }

    private fun installedSize(): Long {
        val pending = ArrayDeque<File>().apply { add(root) }
        var size = 0L
        while (pending.isNotEmpty()) {
            val file = pending.removeLast()
            if (file.parentFile == root && file.name in guestMountDirs) continue
            val stat = Os.lstat(file.path)
            when {
                OsConstants.S_ISDIR(stat.st_mode) -> file.listFiles()?.forEach { pending.add(it) }
                OsConstants.S_ISREG(stat.st_mode) -> size += stat.st_size
            }
        }
        return size
    }

    private fun install(backend: String, replace: Boolean = false): CommandResult {
        restorePreviousRoot()
        if (installed && !replace) return CommandResult(0)
        val probe = if (backend == "chroot") checkRoot() else probe()
        if (probe.exitCode != 0) return probe
        check(base.mkdirs() || base.isDirectory)
        val staging = File(base, "alpine.staging")
        val archive = File.createTempFile("alpine-", ".tar.gz", context.cacheDir)
        try {
            deleteTree(staging)
            check(staging.mkdir())
            download(archive)
            AlpineArchive.extract(archive, staging)
            val check = if (backend == "chroot") {
                runChroot(staging, "/bin/busybox true", timeout = 15, mount = false)
            } else {
                guest(listOf("/bin/busybox", "true"), 15, staging)
            }
            if (check.exitCode != 0) return check
            unmountRootfs(root, backup, staging)
            discardBackup()
            if (root.isDirectory) Os.rename(root.path, backup.path)
            try {
                Os.rename(staging.path, root.path)
                File(base, "alpine.ready").writeText("3.25.0\n")
            } catch (exception: Exception) {
                deleteTree(root)
                restorePreviousRoot()
                throw exception
            }
            discardBackup()
            return CommandResult(0)
        } finally {
            archive.delete()
            deleteTree(staging)
        }
    }

    private fun remove(): CommandResult {
        unmountRootfs(root, backup, File(base, "alpine.staging"))
        File(base, "alpine.ready").delete()
        deleteTree(backup)
        deleteTree(root)
        return CommandResult(0)
    }

    private fun discardBackup() {
        if (!backup.exists()) return
        try {
            deleteTree(backup)
        } catch (_: Exception) {
            val trash = File(base, "alpine.trash-${System.currentTimeMillis()}")
            Os.rename(backup.path, trash.path)
            runCatching { deleteTree(trash) }
        }
    }

    private fun download(archive: File) {
        val connection = URL(alpineUrl).openConnection() as HttpsURLConnection
        connection.connectTimeout = 15000
        connection.readTimeout = 15000
        connection.instanceFollowRedirects = false
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            check(connection.responseCode == 200) { "Alpine mirror returned HTTP ${connection.responseCode}" }
            val started = android.os.SystemClock.elapsedRealtime()
            var total = 0L
            DigestInputStream(connection.inputStream, digest).use { input ->
                archive.outputStream().buffered().use { output ->
                    val buffer = ByteArray(32768)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        check(total <= 32L * 1024 * 1024) { "Alpine download exceeded size limit" }
                        check(android.os.SystemClock.elapsedRealtime() - started < 120000) {
                            "Alpine download timed out"
                        }
                        output.write(buffer, 0, count)
                    }
                }
            }
            val checksum = digest.digest().joinToString("") { "%02x".format(it) }
            check(checksum == alpineSha256) { "Alpine archive checksum mismatch" }
        } finally {
            connection.disconnect()
        }
    }

    private fun ensureChrootMounts(directory: File): CommandResult {
        val work = File(base, "workspace").apply { mkdirs() }
        val mounts = listOf(
            Triple("/proc", File(directory, "proc"), "proc"),
            Triple("/sys", File(directory, "sys"), "bind"),
            Triple("/dev", File(directory, "dev"), "bind"),
            Triple("/dev/pts", File(directory, "dev/pts"), "bind"),
            Triple(work.path, File(directory, "workspace"), "bind"),
        )
        for ((source, target, type) in mounts) {
            if (isMounted(target.path)) continue
            val mount = if (type == "proc") {
                "mkdir -p ${shellQuote(target.path)} && mount -t proc proc ${shellQuote(target.path)}"
            } else {
                "mkdir -p ${shellQuote(target.path)} && mount --bind ${shellQuote(source)} ${shellQuote(target.path)}"
            }
            val result = runSuRoot(mount, mountTimeoutSeconds, mountOutputLimit)
            if (result.exitCode != 0) return result
            if (!isMounted(target.path)) {
                return CommandResult(1, stderr = "Mount point did not appear: ${target.path}")
            }
        }
        return CommandResult(0)
    }

    private fun runChroot(
        directory: File,
        command: String,
        timeout: Long,
        outputLimit: Int? = null,
        mount: Boolean = true,
    ): CommandResult {
        if (!directory.isDirectory) return CommandResult(2, stderr = "Linux root is missing")
        ensureResolvConf(directory)
        if (mount) {
            val mounted = ensureChrootMounts(directory)
            if (mounted.exitCode != 0) return mounted
        }
        val script = "export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin HOME=/root; " +
            "cd /workspace 2>/dev/null || cd /; $command"
        val host = "chroot ${shellQuote(directory.path)} /bin/sh -c ${shellQuote(script)}"
        return runHost(
            listOf("su", "-c", host),
            timeout,
            outputLimit ?: defaultStreamLimit * 2,
        )
    }

    private fun ensureResolvConf(directory: File) {
        val file = File(directory, "etc/resolv.conf")
        if (file.isFile && file.readText().trim().isNotEmpty()) return
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText("nameserver 1.1.1.1\nnameserver 8.8.8.8\n")
        }
    }

    private fun unmountRootfs(vararg directories: File) {
        for (directory in directories) {
            if (!directory.exists()) continue
            val targets = listOf("workspace", "dev/pts", "dev", "sys", "proc")
                .map { File(directory, it).path }
            for (target in targets) {
                if (!isMounted(target)) continue
                runSuRoot(
                    "umount -l ${shellQuote(target)}",
                    unmountTimeoutSeconds,
                    4096,
                )
                check(!isMounted(target)) { "Could not unmount $target" }
            }
            val remaining = mountTargets().filter {
                it == directory.path || it.startsWith(directory.path + "/")
            }
            check(remaining.isEmpty()) {
                "Mount points remain before removing ${directory.name}: ${remaining.joinToString()}"
            }
        }
    }

    private fun isMounted(target: String): Boolean = mountTargets().contains(target)

    private fun mountTargets(): List<String> = runCatching {
        File("/proc/mounts").readLines().mapNotNull { line ->
            line.split(' ').getOrNull(1)
        }
    }.getOrDefault(emptyList())

    private fun shellQuote(value: String): String =
        "'" + value.replace("'", "'\\''") + "'"

    private fun runSuRoot(
        command: String,
        timeout: Long,
        outputLimit: Int,
    ): CommandResult {
        val su = suExecutable()
        val master = runHost(listOf(su, "-M", "-c", command), timeout, outputLimit)
        if (master.exitCode == 0) return master
        return runHost(listOf(su, "-c", command), timeout, outputLimit)
    }

    private fun runHost(
        command: List<String>,
        timeout: Long,
        outputLimit: Int,
    ): CommandResult {
        val process = ProcessBuilder(command).apply {
            directory(context.cacheDir)
            environment().apply {
                val inherited = get("PATH").orEmpty()
                val dirs = suPaths.mapNotNull { File(it).parent }.distinct()
                put(
                    "PATH",
                    dirs.joinToString(":") + if (inherited.isEmpty()) "" else ":$inherited",
                )
            }
        }.start()
        val capture = OutputCapture(outputLimit)
        val readers = listOf(
            thread(isDaemon = true) { capture.read(process.inputStream, capture.stdout) },
            thread(isDaemon = true) { capture.read(process.errorStream, capture.stderr) },
        )
        try {
            process.outputStream.close()
            val deadline = android.os.SystemClock.elapsedRealtime() + TimeUnit.SECONDS.toMillis(timeout)
            var exitCode: Int?
            do {
                exitCode = runCatching { process.exitValue() }.getOrNull()
                if (exitCode != null || android.os.SystemClock.elapsedRealtime() >= deadline) break
                Thread.sleep(25)
            } while (true)
            if (exitCode == null) process.destroy()
            readers.forEach { it.join(1000) }
            return capture.result(exitCode, readers.any { it.isAlive })
        } finally {
            process.destroy()
        }
    }

    private fun guest(
        command: List<String>,
        timeout: Long,
        directory: File = root,
        outputLimit: Int? = null,
    ): CommandResult {
        if (directory == root && !installed) return CommandResult(2, stderr = "Alpine is not installed")
        val scratch = File(context.cacheDir, "linux").apply { mkdirs() }
        val temp = File(scratch, "tmp").apply { mkdirs() }
        val shared = File(scratch, "shm").apply { mkdirs() }
        val work = File(base, "workspace").apply { mkdirs() }
        val bindings = linkedMapOf(
            "/dev" to "/dev",
            "/proc" to "/proc",
            "/sys" to "/sys",
            "/dev/pts" to "/dev/pts",
            shared.path to "/dev/shm",
            temp.path to "/tmp",
            work.path to "/workspace",
        )
        val uptime = android.os.SystemClock.elapsedRealtime() / 1000
        val stubs = mapOf(
            "/proc/uptime" to "$uptime.00 0.00\n",
            "/proc/stat" to "cpu 0 0 0 0 0 0 0 0 0 0\nbtime 0\n",
            "/proc/loadavg" to "0.00 0.00 0.00 1/1 0\n",
            "/proc/vmstat" to "pgpgin 0\npgpgout 0\n",
            "/proc/version" to "Linux version ${Os.uname().release}\n",
            "/etc/resolv.conf" to "nameserver 1.1.1.1\n",
            "/etc/hosts" to "127.0.0.1 localhost\n::1 localhost\n",
        )
        for ((destination, contents) in stubs) {
            if (destination.startsWith("/proc") && File(destination).canRead()) continue
            val file = File(scratch, destination.trim('/').replace('/', '_'))
            file.writeText(contents)
            bindings[file.path] = destination
        }
        val options = listOf("-0", "--link2symlink", "--kill-on-exit", "-r", directory.path) +
            bindings.flatMap { (source, destination) -> listOf("-b", "$source:$destination") } +
            listOf("-w", "/workspace")
        return run(options + command, timeout, outputLimit)
    }

    private fun run(
        arguments: List<String>,
        timeout: Long,
        outputLimit: Int? = null,
    ): CommandResult {
        check(proot.canExecute() && loader.isFile) { "Embedded ARM64 PRoot is missing" }
        val process = ProcessBuilder(listOf(proot.path) + arguments).apply {
            directory(context.cacheDir)
            environment().apply {
                clear()
                put("PATH", "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin")
                put("HOME", "/root")
                put("LANG", "C.UTF-8")
                put("LD_LIBRARY_PATH", native.path)
                put("PROOT_TMP_DIR", context.cacheDir.path)
                put("PROOT_LOADER", loader.path)
                put("PROOT_NO_SECCOMP", "1")
            }
        }.start()
        val capture = OutputCapture(outputLimit)
        val readers = listOf(
            thread(isDaemon = true) { capture.read(process.inputStream, capture.stdout) },
            thread(isDaemon = true) { capture.read(process.errorStream, capture.stderr) },
        )
        try {
            process.outputStream.close()
            val deadline = android.os.SystemClock.elapsedRealtime() + TimeUnit.SECONDS.toMillis(timeout)
            var exitCode: Int?
            do {
                exitCode = runCatching { process.exitValue() }.getOrNull()
                if (exitCode != null || android.os.SystemClock.elapsedRealtime() >= deadline) break
                Thread.sleep(25)
            } while (true)
            if (exitCode == null) process.destroy()
            readers.forEach { it.join(1000) }
            return capture.result(exitCode, readers.any { it.isAlive })
        } finally {
            process.destroy()
        }
    }

    private class OutputCapture(outputLimit: Int?) {
        val stdout = ByteArrayOutputStream()
        val stderr = ByteArrayOutputStream()
        private val lock = Any()
        private val streamLimit = outputLimit ?: defaultStreamLimit
        private var remaining = outputLimit ?: 2 * defaultStreamLimit
        private var truncated = false

        fun result(exitCode: Int?, readersActive: Boolean): CommandResult = synchronized(lock) {
            CommandResult(
                exitCode = exitCode ?: 124,
                stdout = stdout.toString("UTF-8"),
                stderr = stderr.toString("UTF-8"),
                timedOut = exitCode == null,
                truncated = truncated || readersActive,
            )
        }

        fun read(input: InputStream, target: ByteArrayOutputStream) {
            try {
                input.use {
                    val buffer = ByteArray(4096)
                    while (true) {
                        val count = it.read(buffer)
                        if (count == -1) break
                        synchronized(lock) {
                            val copied = minOf(remaining, streamLimit - target.size(), count)
                            target.write(buffer, 0, copied)
                            remaining -= copied
                            if (copied < count) truncated = true
                        }
                    }
                }
            } catch (_: Exception) {
                synchronized(lock) { truncated = true }
            }
        }
    }

    fun close() {
        executor.shutdownNow()
    }

    private data class CommandResult(
        val exitCode: Int,
        val stdout: String = "",
        val stderr: String = "",
        val sizeBytes: Long? = null,
        val timedOut: Boolean = false,
        val truncated: Boolean = false,
    ) {
        fun toMap() = mapOf(
            "ok" to (exitCode == 0),
            "output" to listOf(stdout, stderr, if (timedOut) "Command timed out" else "")
                .filter { it.isNotBlank() }.joinToString("\n"),
            "exitCode" to exitCode,
            "stdout" to stdout,
            "stderr" to stderr,
            "sizeBytes" to sizeBytes,
            "timedOut" to timedOut,
            "truncated" to truncated,
        )
    }

    companion object {
        private const val shellTimeoutSeconds = 30L
        private const val shellOutputLimit = 20 * 1024
        private const val rootShellTimeoutSeconds = 20L
        private const val rootShellOutputLimit = 15 * 1024
        private const val mountTimeoutSeconds = 12L
        private const val mountOutputLimit = 8 * 1024
        private const val unmountTimeoutSeconds = 12L
        private const val defaultStreamLimit = 16 * 1024
        private val guestMountDirs = setOf("proc", "sys", "dev", "workspace")
        private val suPaths = listOf(
            "/system/bin/su",
            "/system/xbin/su",
            "/system/sbin/su",
            "/sbin/su",
            "/su/bin/su",
            "/vendor/bin/su",
            "/product/bin/su",
            "/debug_ramdisk/su",
            "/data/adb/ksu/bin/su",
            "/data/adb/magisk/su",
        )
        private val packageName = Regex("[a-z0-9][a-z0-9+._-]{0,99}")
        private const val alpineUrl =
            "https://dl-cdn.alpinelinux.org/alpine/v3.25/releases/aarch64/alpine-minirootfs-3.25.0-aarch64.tar.gz"
        private const val alpineSha256 =
            "d5b86450b26f7c28fd3a9384615e5b7054d1fb16addcabd8444478598dfb7672"
    }
}

private object AlpineArchive {
    fun extract(archive: File, root: File) {
        val directoryModes = mutableListOf<Pair<File, Int>>()
        val hardLinks = mutableListOf<Pair<File, File>>()
        var expanded = 0L
        var entries = 0
        TarArchiveInputStream(GZIPInputStream(archive.inputStream().buffered())).use { tar ->
            while (true) {
                val entry = tar.nextEntry ?: break
                check(++entries <= 30000 && entry.size in 0L..(96L * 1024 * 1024))
                expanded += entry.size
                check(expanded <= 96L * 1024 * 1024) { "Alpine image exceeds unpacked size limit" }
                val file = path(root, entry.name)
                if (file == root) continue
                check(file.parentFile?.let { it.mkdirs() || it.isDirectory } == true)
                val mode = entry.mode and 511
                when {
                    entry.isDirectory -> {
                        check(!isSymbolicLink(file) && (file.mkdir() || file.isDirectory))
                        directoryModes.add(file to mode)
                    }
                    entry.isSymbolicLink -> {
                        check(entry.linkName.isNotEmpty())
                        Os.symlink(entry.linkName, file.path)
                    }
                    entry.isLink -> hardLinks.add(file to path(root, entry.linkName))
                    entry.isFile && !entry.isSparse -> {
                        check(file.createNewFile()) { "Archive path exists: ${entry.name}" }
                        file.outputStream().use { tar.copyTo(it) }
                        Os.chmod(file.path, mode)
                    }
                    else -> error("Unsupported archive entry: ${entry.name}")
                }
            }
        }
        for ((file, target) in hardLinks) {
            check(target.isFile && !isSymbolicLink(target))
            check(file.parentFile?.canonicalFile?.path?.startsWith(root.path) == true)
            Os.link(target.path, file.path)
        }
        for ((file, mode) in directoryModes.asReversed()) Os.chmod(file.path, mode)
    }

    private fun path(root: File, name: String): File {
        require(!name.startsWith('/') && !name.contains('\u0000'))
        var file = root
        for (part in name.split('/')) {
            if (part.isEmpty() || part == ".") continue
            require(part != ".." && !isSymbolicLink(file))
            file = File(file, part)
        }
        return file
    }
}

private fun isSymbolicLink(file: File): Boolean =
    runCatching { OsConstants.S_ISLNK(Os.lstat(file.path).st_mode) }.getOrDefault(false)

private fun deleteTree(file: File) {
    val stat = runCatching { Os.lstat(file.path) }.getOrNull() ?: return
    if (OsConstants.S_ISDIR(stat.st_mode)) {
        file.listFiles()?.forEach(::deleteTree)
        runCatching { Os.rmdir(file.path) }
    } else {
        runCatching { Os.unlink(file.path) }
    }
    check(runCatching { Os.lstat(file.path) }.isFailure) {
        "Could not remove ${file.name}"
    }
}
