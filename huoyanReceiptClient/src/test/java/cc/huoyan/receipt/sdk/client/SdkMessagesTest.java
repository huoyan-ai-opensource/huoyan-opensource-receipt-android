package cc.huoyan.receipt.sdk.client;

import org.junit.Test;

import cc.huoyan.receipt.sdk.client.internal.SdkMessages;

import static org.junit.Assert.*;

/**
 * 只翻译约定提示；未知服务端正文不得伪装成完整的英文翻译。
 */
public final class SdkMessagesTest {
    @Test
    public void knownPromptsAndStableCodesPreserveTheOriginalFailureAsCause() {
        SdkMessages english = new SdkMessages("en");
        SdkException source = new SdkException("SDK -42：任意授权错误说明", -42, false, null);
        SdkException translated = english.failure(source);
        assertEquals("SDK -42: Activate the device before this operation.", translated.getMessage());
        assertEquals(Integer.valueOf(-42), translated.getCode());
        assertFalse(translated.isResultUnknown());
        assertSame(source, translated.getCause());
        assertEquals("The SDK response is missing items", english.text("SDK 回执缺少 items"));
        assertEquals("The SDK could not be started. The SDK service disconnected. Please try the operation again.",
                english.text("启动收菜 SDK 失败：SDK 服务已断开，请重新操作"));
    }

    @Test
    public void unknownChineseFailureUsesAnEnglishSummaryWithoutTranslatingBusinessData() {
        SdkMessages english = new SdkMessages("en");
        SdkException source = new SdkException("SDK 99999：供应商自由文本与私有详情", 99999, true, null);
        SdkException translated = english.failure(source);
        assertEquals(Integer.valueOf(99999), translated.getCode());
        assertTrue(translated.isResultUnknown());
        assertFalse(translated.getMessage().contains("供应商"));
        assertTrue(translated.getMessage().contains("99999"));
        assertTrue(translated.getMessage().contains("result is unknown"));
        assertSame(source, translated.getCause());
        SdkException alreadyEnglish = new SdkException("SDK 99999: Custom server detail", 99999, false, null);
        assertSame(alreadyEnglish, english.failure(alreadyEnglish));
        assertSame(source, new SdkMessages("zh").failure(source));
        assertEquals("SDK 回执缺少 items", new SdkMessages("zh").text("SDK 回执缺少 items"));
    }
}
