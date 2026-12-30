package studio.nopen.editor

import org.junit.Assert.*
import org.junit.Test
import studio.nopen.editor.runtime.NativeNopenRuntime
import studio.nopen.editor.runtime.NetAllowRule

class NetPolicyTest {
    @Test fun runtimeBackendLabelMatchesApi35Contract() {
        assertEquals("NopenOS API 4.0 (API 1/2A/3.5 uyumlu)", NativeNopenRuntime().backendName)
    }

    @Test fun netAllowRuleAcceptsValidHostPortSpecsAndRejectsWildcards() {
        assertEquals(NetAllowRule("topluyo.com", 443, 443), NetAllowRule.parse("topluyo.com:443"))
        assertEquals(NetAllowRule("*.topluyo.com", 443, 443), NetAllowRule.parse("*.TOPLUYO.COM:443"))
        assertEquals(NetAllowRule("127.0.0.1", 8000, 8100), NetAllowRule.parse("127.0.0.1:8000-8100"))
        assertEquals(NetAllowRule("::1", 8443, 8443), NetAllowRule.parse("[::1]:8443"))

        val list = NetAllowRule.parseList("topluyo.com:443\n127.0.0.1:8080, topluyo.com:443")
        assertEquals(2, list.size)

        val rejected = listOf(
            "",
            "*",
            "*:443",
            "*:*",
            "*.com:443",
            "topluyo.com",
            "topluyo.com:0",
            "topluyo.com:70000",
            "topluyo.com:9000-8000",
            "https://topluyo.com:443",
            "bad host:443",
            "evil.com/path:443",
        )
        for (spec in rejected) {
            assertThrows("Expected rejection for '$spec'", IllegalArgumentException::class.java) {
                NetAllowRule.parse(spec)
            }
        }
    }
}
