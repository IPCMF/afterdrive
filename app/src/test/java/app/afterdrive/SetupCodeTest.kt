package app.afterdrive

import app.afterdrive.sync.SetupCode
import app.afterdrive.sync.WebSync
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class SetupCodeTest {
    @Test fun codesAreSixteenClearCharacters() {
        val codes = List(200) { SetupCode.create() }
        assertTrue(codes.all { it.matches(Regex("[0-9A-HJKMNP-TV-Z]{16}")) }); assertEquals(200, codes.toSet().size)
        assertEquals("ABCD-EFGH-JKMN-PQRS", SetupCode.pretty("ABCDEFGHJKMNPQRS"))
    }

    @Test fun stretchingMatchesTheStandard() {
        val salt = ByteArray(16) { it.toByte() }
        val expected = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec("ABCDEFGHJKMNPQRS".toCharArray(), salt, 5000, 256)).encoded
        assertTrue(expected.contentEquals(SetupCode.stretch("ABCDEFGHJKMNPQRS", salt, 5000)))
    }

    @Test fun repoFieldAcceptsAddresses() {
        for (t in listOf("a/b", " https://github.com/a/b/ ", "github.com/a/b.git", "https://a.github.io/b/", "a.github.io/b/#k=x"))
            assertEquals("a/b", WebSync.cleanRepo(t))
        assertEquals("a/a.github.io", WebSync.cleanRepo("https://a.github.io/"))
    }

    /** A real local sync; the files are left in build/webtest so the web page's own code can be checked against them. */
    @Test fun syncWritesTheLockedKey() {
        val ctx = RuntimeEnvironment.getApplication()
        WebSync.init(ctx); WebSync.repo = "local/test"
        assertTrue(WebSync.status.value.message, WebSync.run(ctx, force = true))
        val from = File(ctx.getExternalFilesDir(null), "webtest")
        assertTrue(File(from, SetupCode.PATH).length() == 4L + 16 + 12 + 32 + 16)
        val to = File("build/webtest").apply { deleteRecursively() }
        from.copyRecursively(to); File(to, "code.txt").writeText(SetupCode.pretty(WebSync.setupCode))
    }
}
