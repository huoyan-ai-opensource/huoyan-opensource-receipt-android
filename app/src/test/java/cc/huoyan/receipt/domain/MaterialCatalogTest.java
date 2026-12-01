package cc.huoyan.receipt.domain;

import org.junit.Test;

import java.util.*;

import static cc.huoyan.receipt.domain.Records.Master;
import static org.junit.Assert.*;

public class MaterialCatalogTest {
    private Master material(String code, String name, String category) {
        Master result = new Master();
        result.code = code;
        result.name = name;
        result.category = category;
        return result;
    }

    private MaterialCatalog catalog(List<Master> items, Set<String> allowed) {
        return new MaterialCatalog(items, allowed, name -> name.equals("白菜") ? "BC" : "SC");
    }

    @Test
    public void searchCombinesNameCodeAndInitialsWithoutLosingLeadingZeros() {
        Master cabbage = material("000123", "白菜", "蔬菜");
        Master lettuce = material("SC02", "生菜", "蔬菜");
        MaterialCatalog index = catalog(Arrays.asList(cabbage, lettuce), null);
        for (String query : Arrays.asList("白菜", "000123", "ＢＣ", "bc 0001", "白菜 00123"))
            assertEquals(cabbage.id, index.filter(query, null).get(0).id);
        assertEquals(1, index.filter("sc02", null).size());
        assertTrue(index.filter("bc sc02", null).isEmpty());
        assertTrue(index.filter("0000123", null).isEmpty());
        assertTrue(index.filter("不存在", null).isEmpty());
    }

    @Test
    public void categoriesCountOnlySelectableMaterialsAndRespectPlanScope() {
        Master cabbage = material("BC01", "白菜", " 蔬菜 ");
        Master potato = material("TD01", "土豆", null);
        Master disabled = material("NO01", "停用", "肉类");
        disabled.enabled = false;
        Master supplier = material("SUP01", "供应商", "供应商");
        supplier.kind = "supplier";
        Master outside = material("OUT01", "计划外", "海鲜");
        MaterialCatalog index = catalog(Arrays.asList(cabbage, potato, disabled, supplier, outside),
                new HashSet<>(Arrays.asList(cabbage.id, potato.id, disabled.id, supplier.id)));
        assertEquals(3, index.categories().size());
        assertNull(index.categories().get(0).value);
        assertEquals(2, index.categories().get(0).count);
        assertEquals("蔬菜", index.categories().get(1).value);
        assertEquals("未分类", index.categories().get(2).label());
        assertEquals(1, index.filter("", "").size());
        assertTrue(index.filter("BC01", "").isEmpty());
        assertEquals(cabbage.id, index.filter("bc", "蔬菜").get(0).id);
        assertNull(index.find(outside.id));
        assertNull(index.find(disabled.id));
        assertTrue(catalog(Arrays.asList(cabbage), Collections.emptySet()).filter("", null).isEmpty());
    }

    @Test
    public void duplicateNamesUseCodeForStableOrderAndIndexIsASnapshot() {
        Master first = material("0001", "白菜", "蔬菜");
        Master second = material("0002", "白菜", "蔬菜");
        MaterialCatalog index = catalog(Arrays.asList(second, first), null);
        first.name = "后来改名";
        first.category = "肉类";
        assertEquals("0001", index.filter("白菜", null).get(0).code);
        assertEquals("0002", index.filter("白菜", null).get(1).code);
        assertEquals("蔬菜", index.find(first.id).category);
    }
}
