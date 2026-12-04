package cc.huoyan.receipt.sdk.client;

import org.junit.Test;

import static org.junit.Assert.*;

/**
 * 语言属于单个连接配置，不能通过可变或全局状态影响其他客户端。
 */
public final class SdkConfigLanguageTest {
    @Test
    public void languageCopiesPreserveTransportAndDoNotModifyExistingConfigurations() {
        SdkConfig aidl = SdkConfig.localAidl();
        SdkConfig englishAidl = aidl.withLanguage("en");
        assertTrue(englishAidl.isAidl());
        assertNull(englishAidl.getEndpoint());
        assertEquals("zh", aidl.getLanguage());
        assertEquals("en", englishAidl.getLanguage());
        assertNotSame(aidl, englishAidl);
        SdkConfig websocket = SdkConfig.lan("192.168.1.20");
        SdkConfig englishWs = websocket.withLanguage("en");
        assertFalse(englishWs.isAidl());
        assertEquals(websocket.getEndpoint(), englishWs.getEndpoint());
        assertEquals("en", englishWs.getLanguage());
        assertEquals("zh", websocket.getLanguage());
        assertEquals("zh", englishWs.withLanguage("zh").getLanguage());
        assertEquals("en", englishWs.getLanguage());
    }

    @Test
    public void unsupportedLanguageIsRejectedBeforeOpeningAnyClient() {
        SdkConfig config = SdkConfig.localWs();
        for (String invalid : new String[]{null, "", "EN", "en-US", " zh", "en ", "fr", "system"})
            assertThrows(IllegalArgumentException.class, () -> config.withLanguage(invalid));
        assertEquals("zh", config.getLanguage());
    }
}
