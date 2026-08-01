package com.allenwdk.multiworldextra;

import net.minecraft.resources.Identifier;
import org.ladysnake.cca.api.v3.component.ComponentKey;
import org.ladysnake.cca.api.v3.component.ComponentRegistryV3;
import org.ladysnake.cca.api.v3.entity.EntityComponentFactoryRegistry;
import org.ladysnake.cca.api.v3.entity.RespawnCopyStrategy;

/** CCA component key and registration for per-world inventory. */
public final class ModComponents {
    public static final Identifier ID = Identifier.fromNamespaceAndPath("multiworld-extra", "per_world_inventory");
    public static final ComponentKey<PerWorldInventoryComponent> COMPONENT_KEY;

    static {
        COMPONENT_KEY = ComponentRegistryV3.INSTANCE.getOrCreate(ID, PerWorldInventoryComponent.class);
    }

    private ModComponents() {}



}
