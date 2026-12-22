package studio.nopen.runner

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException

class PackagesTest {
    @Test fun exactSizeIsAcceptedAndOversizedDocumentsFail() {
        val bytes = ByteArray(17_000) { it.toByte() }
        assertArrayEquals(bytes, ByteArrayInputStream(bytes).readPackage(bytes.size))
        assertThrows(IOException::class.java) { ByteArrayInputStream(bytes).readPackage(bytes.size - 1) }
    }
}
