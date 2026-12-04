package com.untamed.clanwar;

import java.util.List;
import java.util.Locale;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.components.CustomModelDataComponent;

final class ItemModels {

    private ItemModels() {
    }

    static NamespacedKey key(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        return NamespacedKey.fromString(text.trim().toLowerCase(Locale.ROOT));
    }

    static void apply(ItemMeta meta, String itemModel, int customModelData) {
        if (meta == null) {
            return;
        }
        NamespacedKey modelKey = key(itemModel);
        if (modelKey != null) {
            meta.setItemModel(modelKey);
        }
        if (customModelData > 0) {
            CustomModelDataComponent component = meta.getCustomModelDataComponent();
            component.setFloats(List.of((float) customModelData));
            meta.setCustomModelDataComponent(component);
        }
    }
}
