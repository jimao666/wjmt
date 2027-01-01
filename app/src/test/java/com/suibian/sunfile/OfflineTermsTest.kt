package com.suibian.sunfile

import com.suibian.sunfile.data.OfflineTerms
import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class OfflineTermsTest {
    @Test fun exactBidirectionalLookupAndIdentifierNormalization() {
        assertEquals("文件", OfflineTerms.lookup(" FILE ").single().chinese)
        assertEquals("file", OfflineTerms.lookup("文件").single().english)
        assertEquals("只读", OfflineTerms.lookup("read_only").single().chinese)
        assertEquals("返回值", OfflineTerms.lookup("return-value").single().chinese)
        assertTrue(OfflineTerms.lookup("copy all files").isEmpty())
        assertTrue(OfflineTerms.lookup("").isEmpty())
        assertTrue(OfflineTerms.lookup("x".repeat(129)).isEmpty())
    }
    @Test fun matchingDoesNotDependOnDeviceLocale() {
        val old = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertEquals("文件", OfflineTerms.lookup("FILE").single().chinese)
        } finally { Locale.setDefault(old) }
    }
}
