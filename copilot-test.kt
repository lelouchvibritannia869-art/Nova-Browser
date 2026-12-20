import java.io.FileInputStream
import java.io.InputStream

// Test-only code: intentionally contains two review targets.
// Harmless follow-up commit to verify review_on_push behavior.
fun readPreview(path: String?): String {
    val input: InputStream = FileInputStream(path!!) // Bug 1: nullable path can cause a NullPointerException.
    return input.readBytes().decodeToString() // Bug 2: input stream is never closed.
}
