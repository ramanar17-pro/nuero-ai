package com.ramanar.nuero

import java.io.File
import java.io.FileOutputStream

/**
 * Saving that survives a crash or a dead battery (launch plan #10): the new text goes to a temporary file
 * first, is flushed to the disk, then replaces the old file in one step. A file that can't be read is kept
 * aside (".damaged-<time>") instead of being overwritten by an empty one, so meal history is never lost silently.
 */
object SafeFile {
    fun write(file: File, text: String) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, file.name + ".tmp")
        FileOutputStream(temp).use { out ->
            out.write(text.toByteArray(Charsets.UTF_8))
            out.flush()
            out.fd.sync()
        }
        if (!temp.renameTo(file)) {  // some file systems won't replace; then delete and rename
            file.delete()
            check(temp.renameTo(file)) { "Couldn't save ${file.name}" }
        }
    }

    /** Moves a file that couldn't be read out of the way, keeping it; returns where it went. */
    fun keepDamaged(file: File, now: Long = System.currentTimeMillis()): File {
        val aside = File(file.parentFile, "${file.name}.damaged-$now")
        file.renameTo(aside)
        return aside
    }
}
