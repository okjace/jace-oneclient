package company.jace.e2e.testmod;

import net.fabricmc.api.ClientModInitializer;

public final class TestMod implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		System.setProperty("jace.e2e.testmod", "started");
		org.slf4j.LoggerFactory.getLogger("jace-e2e-testmod").info("JACE E2E TESTMOD STARTED");
	}
}
