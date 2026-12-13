package app.banread.reader

import java.io.File

internal object NodeBridgeTestHelper {

    fun resolveRepoRoot(startDir: File = File(System.getProperty("user.dir") ?: ".")): File {
        var dir: File? = startDir.absoluteFile.canonicalFile
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile ||
                File(dir, "module-reader/src/main/assets/reader/reader_bridge.js").isFile
            ) {
                return dir
            }
            if (File(dir, "src/main/assets/reader/reader_bridge.js").isFile &&
                dir.name == "module-reader"
            ) {
                return dir.parentFile ?: dir
            }
            dir = dir.parentFile
        }
        throw AssertionError(
            "Unable to locate repository root starting from '${startDir.absolutePath}'. " +
                "Expected settings.gradle.kts or module-reader/src/main/assets/reader/reader_bridge.js.",
        )
    }

    fun resolveReaderAsset(
        relativePath: String,
        startDir: File = File(System.getProperty("user.dir") ?: "."),
    ): File {
        val repoRoot = resolveRepoRoot(startDir)
        val cleanRel = relativePath.trimStart('/')
        val candidate = File(repoRoot, "module-reader/src/main/assets/reader/$cleanRel")
        if (candidate.isFile) {
            return candidate
        }
        val directCandidate = File(repoRoot, "src/main/assets/reader/$cleanRel")
        if (directCandidate.isFile) {
            return directCandidate
        }
        throw AssertionError(
            "Reader asset '$relativePath' not found at '${candidate.absolutePath}' " +
                "(resolved from '${startDir.absolutePath}').",
        )
    }

    fun resolveNodeExecutable(): String {
        val envBin = System.getenv("NODE_BIN")?.trim()
        if (!envBin.isNullOrEmpty()) {
            val envFile = File(envBin)
            if (envFile.isFile && envFile.canExecute()) {
                return envFile.absolutePath
            }
            throw AssertionError("NODE_BIN='$envBin' is not an executable file.")
        }

        val pathEnv = System.getenv("PATH").orEmpty()
        for (entry in pathEnv.split(File.pathSeparatorChar)) {
            if (entry.isBlank()) continue
            val candidate = File(entry, "node")
            if (candidate.isFile && candidate.canExecute()) {
                return candidate.absolutePath
            }
        }

        val home = System.getProperty("user.home").orEmpty()
        val fallbackDirs = buildList {
            if (home.isNotBlank()) {
                addAll(
                    File(home, ".local/share/nodejs")
                        .listFiles { f -> f.isDirectory }
                        ?.sortedByDescending { it.name }
                        ?.map { File(it, "bin/node") }
                        .orEmpty(),
                )
                addAll(
                    File(home, ".nvm/versions/node")
                        .listFiles { f -> f.isDirectory }
                        ?.sortedByDescending { it.name }
                        ?.map { File(it, "bin/node") }
                        .orEmpty(),
                )
            }
            add(File("/usr/local/bin/node"))
            add(File("/usr/bin/node"))
        }

        for (candidate in fallbackDirs) {
            if (candidate.isFile && candidate.canExecute()) {
                return candidate.absolutePath
            }
        }

        throw AssertionError(
            "Node.js executable not found in NODE_BIN, PATH, ~/.local/share/nodejs, ~/.nvm, /usr/local/bin, or /usr/bin.",
        )
    }
}
