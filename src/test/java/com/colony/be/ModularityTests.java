package com.colony.be;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

/** Fails if a module reaches into another module's internal package or modules depend on each other in a cycle. */
class ModularityTests {

	@Test
	void verifiesModuleBoundaries() {
		ApplicationModules.of(ColonyBeApplication.class).verify();
	}
}
