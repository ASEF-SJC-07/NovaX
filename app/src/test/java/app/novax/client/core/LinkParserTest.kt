package app.novax.client.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkParserTest {
    @Test
    fun proxyOnlyYamlIsPreservedAsNativeMihomoProfile() {
        val yaml = """
            proxies:
              - name: "legacy-ss"
                type: ss
                server: 192.0.2.10
                port: 443
                cipher: aes-128-gcm
                password: test-password
              - name: "modern-hysteria"
                type: hysteria2
                server: 192.0.2.20
                port: 8443
                password: test-password
        """.trimIndent()

        val profiles = LinkParser.parseAny(yaml)

        assertEquals(1, profiles.size)
        assertEquals("clash", profiles.single().type)
        assertEquals(yaml, profiles.single().link)
    }

    @Test
    fun providerBasedYamlIsPreservedAsNativeMihomoProfile() {
        val yaml = """
            proxy-providers:
              remote:
                type: http
                url: https://example.invalid/subscription
                path: ./providers/remote.yaml
                interval: 3600
            proxy-groups:
              - name: PROXY
                type: select
                use:
                  - remote
            rules:
              - MATCH,PROXY
        """.trimIndent()

        val profiles = LinkParser.parseAny(yaml)

        assertEquals(1, profiles.size)
        assertEquals("clash", profiles.single().type)
        assertEquals(yaml, profiles.single().link)
        assertTrue(profiles.single().name.isNotBlank())
    }
}
