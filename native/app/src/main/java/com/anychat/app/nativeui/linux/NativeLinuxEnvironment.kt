package com.anychat.app.nativeui.linux

import android.content.Context
import android.system.Os
import android.system.OsConstants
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
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class LinuxProgress(val stage: String = "", val bytes: Long = 0, val total: Long? = null)

internal class NativeLinuxEnvironment(private val context: Context) {
    private val executor = Executors.newSingleThreadExecutor()
    private val busy = AtomicBoolean()
    private val activeProcess = java.util.concurrent.atomic.AtomicReference<Process?>(null)
    private val stdioProcesses = java.util.concurrent.ConcurrentHashMap.newKeySet<Process>()
    private val base = File(context.filesDir, "linux")
    private val native = File(context.applicationInfo.nativeLibraryDir)
    private val proot = File(native, "libproot.so")
    private val loader = File(native, "libproot-loader.so")

    private val mutableProgress = MutableStateFlow(LinuxProgress())
    val progress = mutableProgress.asStateFlow()

    suspend fun execute(action: String, distro: String = "alpine", backend: String = "proot", argument: String = ""): CommandResult =
        suspendCancellableCoroutine { continuation ->
            require(distro in distros && backend in setOf("proot", "chroot"))
            if (!busy.compareAndSet(false, true)) {
                continuation.resumeWithException(IllegalStateException("Linux environment is busy"))
                return@suspendCancellableCoroutine
            }
            val running = AtomicBoolean(false)
            try {
                val future = executor.submit {
                    running.set(true)
                    mutableProgress.value = LinuxProgress(action)
                    val completed = try {
                        if (!continuation.isActive) return@submit
                        if (action in setOf("install", "reinstall", "remove")) check(stdioProcesses.isEmpty()) { "A local MCP server is running" }
                        val outcome = when (action) {
                            "probe" -> if (backend == "chroot") checkRoot() else probe()
                            "checkRoot" -> checkRoot()
                            "status" -> { restorePreviousRoot(distro); CommandResult(if (installed(distro)) 0 else 1) }
                            "info" -> {
                                restorePreviousRoot(distro)
                                if (installed(distro)) CommandResult(0, sizeBytes = installedSize(distro)) else CommandResult(1)
                            }
                            "install" -> install(distro, backend, false)
                            "reinstall" -> install(distro, backend, true)
                            "remove" -> remove(distro)
                            "package" -> {
                                require(packageName.matches(argument)) { "Invalid package name" }
                                val command = if (distro == "debian") {
                                    "apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends $argument"
                                } else "/sbin/apk add --no-cache $argument"
                                if (backend == "chroot") runChroot(root(distro), command, 300)
                                else guest(distro, listOf("/bin/sh", "-c", command), 300)
                            }
                            "runShell" -> {
                                require(argument.isNotBlank() && argument.length <= 16000)
                                if (backend == "chroot") runChroot(root(distro), argument, shellTimeoutSeconds, shellOutputLimit)
                                else guest(distro, listOf("/bin/sh", "-c", argument), shellTimeoutSeconds, outputLimit = shellOutputLimit)
                            }
                            "runRootShell" -> {
                                require(argument.isNotBlank() && argument.length <= 16000)
                                runHost(listOf(suExecutable(), "-c", argument), rootShellTimeoutSeconds, rootShellOutputLimit)
                            }
                            else -> error("Unknown Linux operation")
                        }
                        Result.success(outcome)
                    } catch (exception: Exception) {
                        Result.failure(exception)
                    } finally {
                        mutableProgress.value = LinuxProgress()
                        busy.set(false)
                    }
                    if (continuation.isActive) completed.fold({ continuation.resume(it) }, { continuation.resumeWithException(it) })
                }
                continuation.invokeOnCancellation {
                    cancelRunning()
                    if (running.get()) future.cancel(true)
                }
            } catch (failure: RejectedExecutionException) {
                busy.set(false)
                continuation.resumeWithException(failure)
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

    private fun root(distro: String) = File(base, distro)

    private fun ready(distro: String) = File(base, "$distro.ready")

    private fun backup(distro: String) = File(base, "$distro.previous")

    private fun staging(distro: String) = File(base, "$distro.staging")

    private fun installed(distro: String) =
        ready(distro).isFile && root(distro).isDirectory

    private fun distroLabel(distro: String) = if (distro == "debian") "Debian" else "Alpine"

    private fun restorePreviousRoot(distro: String) {
        val root = root(distro)
        val backup = backup(distro)
        if (!root.exists() && backup.isDirectory && ready(distro).isFile) {
            requireUnmounted(backup)
            Os.rename(backup.path, root.path)
        }
    }

    private fun installedSize(distro: String): Long {
        val root = root(distro)
        val pending = ArrayDeque<File>().apply { add(root) }
        var size = 0L
        while (pending.isNotEmpty()) {
            val file = pending.removeLast()
            if (file.parentFile == root && file.name in guestMountDirs) continue
            val stat = runCatching { Os.lstat(file.path) }.getOrNull() ?: continue
            when {
                OsConstants.S_ISDIR(stat.st_mode) -> file.listFiles()?.forEach { pending.add(it) }
                OsConstants.S_ISREG(stat.st_mode) -> size += stat.st_size
            }
        }
        return size
    }

    private fun install(distro: String, backend: String, replace: Boolean = false): CommandResult {
        restorePreviousRoot(distro)
        if (installed(distro) && !replace) return CommandResult(0)
        val probe = if (backend == "chroot") checkRoot() else probe()
        if (probe.exitCode != 0) return probe
        check(base.mkdirs() || base.isDirectory)
        val root = root(distro)
        val backup = backup(distro)
        val staging = staging(distro)
        val archive = File.createTempFile("linux-$distro-", ".tar.gz", context.cacheDir)
        try {
            deleteEnvironment(staging)
            check(staging.mkdir())
            mutableProgress.value = LinuxProgress("download")
            download(archive, distro)
            mutableProgress.value = LinuxProgress("extract")
            LinuxArchive.extract(archive, staging)
            mutableProgress.value = LinuxProgress("verify")
            val check = if (backend == "chroot") {
                runChroot(staging, "/bin/sh -c true", timeout = 15, mount = false)
            } else {
                guest(distro, listOf("/bin/sh", "-c", "true"), 15, staging)
            }
            if (check.exitCode != 0) return check
            unmountRootfs(root, backup, staging)
            discardBackup(distro)
            if (root.isDirectory) Os.rename(root.path, backup.path)
            try {
                Os.rename(staging.path, root.path)
                ready(distro).writeText(if (distro == "debian") "13\n" else "3.25.0\n")
            } catch (exception: Exception) {
                deleteEnvironment(root)
                restorePreviousRoot(distro)
                throw exception
            }
            discardBackup(distro)
            return CommandResult(0)
        } finally {
            archive.delete()
            deleteEnvironment(staging)
        }
    }

    private fun remove(distro: String): CommandResult {
        val root = root(distro)
        val backup = backup(distro)
        val staging = staging(distro)
        unmountRootfs(root, backup, staging)
        ready(distro).delete()
        deleteEnvironment(backup)
        deleteEnvironment(root)
        deleteEnvironment(staging)
        return CommandResult(0)
    }

    private fun discardBackup(distro: String) {
        val backup = backup(distro)
        if (!backup.exists()) return
        try {
            deleteEnvironment(backup)
        } catch (_: Exception) {
            requireUnmounted(backup)
            val trash = File(base, "$distro.trash-${System.currentTimeMillis()}")
            Os.rename(backup.path, trash.path)
            runCatching { deleteEnvironment(trash) }
        }
    }

    private fun deleteEnvironment(file: File) {
        if (!file.exists()) return
        val basePath = base.canonicalFile.path + File.separator
        val target = file.canonicalFile.path
        check(target.startsWith(basePath) && !isSymbolicLink(file)) {
            "Refusing to remove outside the Linux folder"
        }
        requireUnmounted(file)
        try {
            deleteTree(file)
            if (!file.exists()) return
        } catch (_: Exception) {
            // Chroot package managers can leave root-owned files behind.
        }
        val su = findSu() ?: throw IllegalStateException("Could not remove ${file.name}")
        requireUnmounted(file)
        val result = runHost(
            listOf(su.path, "-M", "-c", "rm -rf -- ${shellQuote(target)}"),
            60,
            4096,
        )
        check(result.exitCode == 0 || !file.exists()) {
            result.stderr.ifBlank { "Could not remove ${file.name}" }
        }
        check(!file.exists()) { "Could not remove ${file.name}" }
    }

    private fun download(archive: File, distro: String) {
        val label = distroLabel(distro)
        val source = when (distro) {
            "debian" -> debianUrl
            else -> alpineUrl
        }
        val digestValue = when (distro) {
            "debian" -> debianSha256
            else -> alpineSha256
        }
        val downloadLimit = when (distro) {
            "debian" -> 64L * 1024 * 1024
            else -> 32L * 1024 * 1024
        }
        val connection = URL(source).openConnection() as HttpsURLConnection
        connection.connectTimeout = 15000
        connection.readTimeout = 15000
        connection.instanceFollowRedirects = false
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            check(connection.responseCode == 200) {
                "$label mirror returned HTTP ${connection.responseCode}"
            }
            val started = android.os.SystemClock.elapsedRealtime()
            var total = 0L
            DigestInputStream(connection.inputStream, digest).use { input ->
                archive.outputStream().buffered().use { output ->
                    val buffer = ByteArray(32768)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        mutableProgress.value = LinuxProgress("download", total, connection.contentLengthLong.takeIf { it > 0 })
                        check(total <= downloadLimit) { "$label download exceeded size limit" }
                        check(android.os.SystemClock.elapsedRealtime() - started < 180000) {
                            "$label download timed out"
                        }
                        output.write(buffer, 0, count)
                    }
                }
            }
            val checksum = digest.digest().joinToString("") { "%02x".format(it) }
            check(checksum == digestValue) { "$label archive checksum mismatch" }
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
                if (target !in mountSnapshot()) continue
                runSuRoot(
                    "umount -l ${shellQuote(target)}",
                    unmountTimeoutSeconds,
                    4096,
                )
                check(target !in mountSnapshot()) { "Could not unmount $target" }
            }
            requireUnmounted(directory)
        }
    }

    private fun requireUnmounted(directory: File) {
        val paths = setOf(directory.path, directory.canonicalFile.path)
        val remaining = mountSnapshot().filter { target ->
            paths.any { target == it || target.startsWith("$it/") }
        }
        check(remaining.isEmpty()) {
            "Mount points remain before removing ${directory.name}: ${remaining.joinToString()}"
        }
    }

    private fun isMounted(target: String): Boolean = mountSnapshot().contains(target)

    private fun mountTargets(): List<String> = appMountTargets().orEmpty()

    private fun appMountTargets(): List<String>? = runCatching {
        File("/proc/mounts").readLines().mapNotNull { line ->
            line.split(' ').getOrNull(1)
        }.filter { it.isNotBlank() }
    }.getOrNull()

    /**
     * Mounts created with `su -M` can live in a different mount namespace than
     * the app process, so checking only `/proc/mounts` can miss them. For
     * deletion we read both namespaces and fail closed if neither is readable.
     */
    private fun mountSnapshot(): List<String> {
        val app = appMountTargets()
        val hasRoot = findSu() != null
        val root = if (hasRoot) rootMountTargets() else null
        check(app != null || root != null) {
            "Could not inspect mount points; refusing to continue"
        }
        check(!hasRoot || root != null) {
            "Could not inspect the root mount namespace; refusing to continue"
        }
        return ((app ?: emptyList()) + (root ?: emptyList())).distinct()
    }

    private fun rootMountTargets(): List<String>? {
        val su = findSu() ?: return null
        val output = runHost(
            listOf(su.path, "-M", "-c", "cat /proc/mounts"),
            12,
            1 shl 20,
        ).let { result ->
            if (result.exitCode == 0) {
                if (result.truncated) null else result.stdout
            } else {
                val fallback = runHost(
                    listOf(su.path, "-c", "cat /proc/mounts"),
                    12,
                    1 shl 20,
                )
                if (fallback.exitCode == 0 && !fallback.truncated) fallback.stdout else null
            }
        } ?: return null
        return output.lines().mapNotNull { line ->
            line.split(' ').getOrNull(1)
        }.filter { it.isNotBlank() }
    }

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
        activeProcess.set(process)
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
            activeProcess.compareAndSet(process, null)
            process.destroy()
        }
    }

    /** Kills the shell currently executing so "Stop" does not leave it running. */
    private fun cancelRunning() {
        activeProcess.getAndSet(null)?.let { process ->
            runCatching { process.destroy() }
            if (android.os.Build.VERSION.SDK_INT >= 26) runCatching { process.destroyForcibly() }
        }
    }

    private fun guest(
        distro: String,
        command: List<String>,
        timeout: Long,
        directory: File = root(distro),
        outputLimit: Int? = null,
    ): CommandResult {
        if (directory == root(distro) && !installed(distro)) {
            return CommandResult(2, stderr = "${distroLabel(distro)} is not installed")
        }
        return run(guestOptions(directory) + command, timeout, outputLimit)
    }

    private fun guestOptions(directory: File): List<String> {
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
        return options
    }

    private fun run(
        arguments: List<String>,
        timeout: Long,
        outputLimit: Int? = null,
    ): CommandResult {
        val process = startProot(arguments)
        val capture = OutputCapture(outputLimit)
        val readers = listOf(
            thread(isDaemon = true) { capture.read(process.inputStream, capture.stdout) },
            thread(isDaemon = true) { capture.read(process.errorStream, capture.stderr) },
        )
        activeProcess.set(process)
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
            activeProcess.compareAndSet(process, null)
            process.destroy()
        }
    }

    private fun startProot(arguments: List<String>): Process {
        check(proot.canExecute() && loader.isFile) { "Embedded ARM64 PRoot is missing" }
        return ProcessBuilder(listOf(proot.path) + arguments).apply {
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
    }

    suspend fun openStdio(distro: String, command: String, arguments: List<String>): Process {
        var created: Process? = null
        try {
            return withContext(Dispatchers.IO) {
                require(distro in distros && installed(distro))
                require(command.isNotBlank() && command.length <= 512 && arguments.size <= 32 && arguments.all { it.length <= 2048 })
                check(busy.compareAndSet(false, true)) { "Linux environment is busy" }
                try {
                    startProot(guestOptions(root(distro)) + listOf(command) + arguments).also {
                        created = it
                        stdioProcesses.add(it)
                    }
                } finally { busy.set(false) }
            }
        } catch (failure: Exception) {
            created?.let(::closeStdio)
            throw failure
        }
    }

    fun closeStdio(process: Process) {
        stdioProcesses.remove(process)
        runCatching { process.destroy() }
        if (android.os.Build.VERSION.SDK_INT >= 26) runCatching { process.destroyForcibly() }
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
        cancelRunning()
        stdioProcesses.toList().forEach(::closeStdio)
        executor.shutdownNow()
    }

    data class CommandResult(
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
        private val distros = setOf("alpine", "debian")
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
        private const val debianCommit = "c6456e3451089a15330de6fa33c75d47fa1ef247"
        private const val debianUrl =
            "https://raw.githubusercontent.com/debuerreotype/docker-debian-artifacts/" +
                "$debianCommit/dist-arm64v8/trixie/slim/oci/blobs/rootfs.tar.gz"
        private const val debianSha256 =
            "9ecb652be573c707bd41b8b97f2597c2edd52a5ca421b966f5c8fc8a118ba6ed"
    }
}

private object LinuxArchive {
    fun extract(archive: File, root: File) {
        val directoryModes = mutableListOf<Pair<File, Int>>()
        val hardLinks = mutableListOf<Pair<File, File>>()
        var expanded = 0L
        var entries = 0
        TarArchiveInputStream(GZIPInputStream(archive.inputStream().buffered())).use { tar ->
            while (true) {
                val entry = tar.nextEntry ?: break
                check(++entries <= 100000 && entry.size in 0L..(128L * 1024 * 1024))
                expanded += entry.size
                check(expanded <= 256L * 1024 * 1024) { "Linux image exceeds unpacked size limit" }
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
        val canonicalRoot = root.canonicalFile.path
        for ((file, target) in hardLinks) {
            check(target.isFile && !isSymbolicLink(target))
            check(file.parentFile?.canonicalFile?.path?.startsWith(canonicalRoot) == true)
            check(file.parentFile?.let { it.mkdirs() || it.isDirectory } == true)
            target.inputStream().use { input ->
                file.outputStream().use { output -> input.copyTo(output) }
            }
            Os.chmod(file.path, Os.lstat(target.path).st_mode and 511)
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
    if (!isSymbolicLink(file)) file.listFiles()?.forEach(::deleteTree)
    check(file.delete() || !file.exists()) { "Could not remove ${file.name}" }
}
