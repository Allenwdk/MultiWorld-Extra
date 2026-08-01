package com.allenwdk.multiworldextra;

import org.ladysnake.cca.api.v3.entity.EntityComponentFactoryRegistry;
import org.ladysnake.cca.api.v3.entity.EntityComponentInitializer;
import org.ladysnake.cca.api.v3.entity.RespawnCopyStrategy;

/** CCA entity component initializer — registered via fabric.mod.json entrypoints. */
public class ModComponentsInitializer implements EntityComponentInitializer {
    @Override
    public void registerEntityComponentFactories(EntityComponentFactoryRegistry registry) {
        registry.registerForPlayers(
            ModComponents.COMPONENT_KEY,
            p -> new PerWorldInventoryComponent(),
            RespawnCopyStrategy.ALWAYS_COPY
        );
    }
}
