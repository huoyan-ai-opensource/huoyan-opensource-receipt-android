package cc.huoyan.receipt.ui;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class MaterialInitialsTest {
    @Test
    public void systemChineseIndexProducesSearchableInitials() {
        MaterialInitials initials = new MaterialInitials();
        assertEquals("BC", initials.of("白菜"));
        assertEquals("SC", initials.of("生菜"));
        assertEquals("XHS", initials.of("西红柿"));
        assertEquals("ABC01BC", initials.of("ABC-01 白菜"));
    }
}
