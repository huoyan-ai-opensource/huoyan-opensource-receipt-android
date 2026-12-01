package cc.huoyan.receipt.domain;

import java.text.Collator;
import java.text.Normalizer;
import java.util.*;
import java.util.function.Function;

import static cc.huoyan.receipt.domain.Records.Master;

/**
 * 物料选择的只读索引；分类来自真实资料，不根据名称猜测。
 */
public final class MaterialCatalog {
    public static final class Item {
        public final String id, name, code, unit, specification, category;
        private final String nameKey, codeKey, initials;

        Item(Master master, Function<String, String> initialIndex) {
            id = master.id;
            name = text(master.name);
            code = text(master.code);
            unit = text(master.unit);
            specification = text(master.specification);
            category = text(master.category);
            nameKey = normalize(name);
            codeKey = normalize(code);
            initials = normalize(initialIndex.apply(name));
        }

        boolean matches(String[] terms) {
            for (String term : terms)
                if (!nameKey.contains(term) && !codeKey.contains(term) && !initials.contains(term))
                    return false;
            return true;
        }
    }

    public static final class Category {
        /**
         * null 为全部，空串为未分类，其余为资料中的分类值。
         */
        public final String value;
        public final int count;

        Category(String value, int count) {
            this.value = value;
            this.count = count;
        }

        public String label() {
            return value == null ? "全部" : value.isEmpty() ? "未分类" : value;
        }
    }

    private final List<Item> items;
    private final List<Category> categories;

    public MaterialCatalog(List<Master> source, Set<String> allowed, Function<String, String> initials) {
        Collator collator = Collator.getInstance(Locale.CHINA);
        List<Item> indexed = new ArrayList<>();
        Map<String, Integer> counts = new TreeMap<>(collator);
        for (Master master : source) {
            if (!"material".equals(master.kind) || !master.enabled || (allowed != null && !allowed.contains(master.id)))
                continue;
            Item item = new Item(master, initials);
            indexed.add(item);
            counts.put(item.category, counts.getOrDefault(item.category, 0) + 1);
        }
        indexed.sort((left, right) -> {
            int name = collator.compare(left.name, right.name);
            return name != 0 ? name : left.code.compareTo(right.code);
        });
        items = Collections.unmodifiableList(indexed);
        List<Category> groups = new ArrayList<>();
        groups.add(new Category(null, items.size()));
        for (Map.Entry<String, Integer> entry : counts.entrySet())
            if (!entry.getKey().isEmpty())
                groups.add(new Category(entry.getKey(), entry.getValue()));
        if (counts.containsKey("")) groups.add(new Category("", counts.get("")));
        categories = Collections.unmodifiableList(groups);
    }

    public List<Category> categories() {
        return categories;
    }

    public Item find(String id) {
        for (Item item : items) if (item.id.equals(id)) return item;
        return null;
    }

    public List<Item> filter(String query, String category) {
        String key = normalize(query);
        String[] terms = key.isEmpty() ? new String[0] : key.split("\\s+");
        List<Item> result = new ArrayList<>();
        for (Item item : items)
            if ((category == null || item.category.equals(category)) && item.matches(terms))
                result.add(item);
        return result;
    }

    private static String normalize(String value) {
        return Normalizer.normalize(text(value), Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
    }

    private static String text(String value) {
        return value == null ? "" : value.trim();
    }
}
