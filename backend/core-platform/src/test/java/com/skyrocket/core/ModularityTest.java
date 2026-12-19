package com.skyrocket.core;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

class ModularityTest {

    @Test
    void les_modules_respectent_leurs_frontieres() {
        ApplicationModules.of(CorePlatformApplication.class).verify();
    }
}
