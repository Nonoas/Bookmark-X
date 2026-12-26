package indi.bookmarkx.mcp;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BookmarkMcpSecurityUtilTest {

    @Test
    void loopbackCheckShouldOnlyAllowLoopbackAddresses() {
        assertTrue(BookmarkMcpSecurityUtil.isLoopback("127.0.0.1"));
        assertTrue(BookmarkMcpSecurityUtil.isLoopback("localhost"));
        assertFalse(BookmarkMcpSecurityUtil.isLoopback("192.168.1.10"));
    }

    @Test
    void hostCheckShouldOnlyAllowLocalhostAndLoopback() {
        int port = BookmarkMcpConfig.DEFAULT_PORT;

        assertTrue(BookmarkMcpSecurityUtil.isAllowedHost("127.0.0.1:" + port, port));
        assertTrue(BookmarkMcpSecurityUtil.isAllowedHost("localhost:" + port, port));
        assertFalse(BookmarkMcpSecurityUtil.isAllowedHost("example.com:" + port, port));
        assertFalse(BookmarkMcpSecurityUtil.isAllowedHost("localhost:9999", port));
    }

    @Test
    void originCheckShouldRejectCrossOriginRequests() {
        int port = BookmarkMcpConfig.DEFAULT_PORT;

        assertTrue(BookmarkMcpSecurityUtil.isAllowedOrigin(null, port));
        assertTrue(BookmarkMcpSecurityUtil.isAllowedOrigin("http://127.0.0.1:" + port, port));
        assertTrue(BookmarkMcpSecurityUtil.isAllowedOrigin("http://localhost:" + port, port));
        assertFalse(BookmarkMcpSecurityUtil.isAllowedOrigin("http://127.0.0.1:9999", port));
        assertFalse(BookmarkMcpSecurityUtil.isAllowedOrigin("http://example.com:" + port, port));
    }

    @Test
    void passwordCheckShouldUseBearerToken() {
        assertTrue(BookmarkMcpSecurityUtil.isAuthorized("", null));
        assertTrue(BookmarkMcpSecurityUtil.isAuthorized("secret", "Bearer secret"));
        assertFalse(BookmarkMcpSecurityUtil.isAuthorized("secret", null));
        assertFalse(BookmarkMcpSecurityUtil.isAuthorized("secret", "Basic secret"));
        assertFalse(BookmarkMcpSecurityUtil.isAuthorized("secret", "Bearer other"));
    }
}
