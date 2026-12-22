package com.colony.be.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.security.KeyPairGenerator;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class OidcConfigTest {

	@Test
	void configuredPemIsUsedWithStableKeyId() throws Exception {
		var gen = KeyPairGenerator.getInstance("RSA");
		gen.initialize(2048);
		var pair = gen.generateKeyPair();
		var pem = "-----BEGIN PRIVATE KEY-----\n"
				+ Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(pair.getPrivate().getEncoded())
				+ "\n-----END PRIVATE KEY-----\n";

		var key = OidcConfig.rsaKey(pem);

		assertEquals(pair.getPublic(), key.toRSAPublicKey());
		assertEquals(key.getKeyID(), OidcConfig.rsaKey(pem).getKeyID()); // kid survives restarts
	}

	@Test
	void blankKeyGeneratesAFreshOneEachTime() throws Exception {
		assertNotEquals(OidcConfig.rsaKey("").getKeyID(), OidcConfig.rsaKey(null).getKeyID());
	}

	@Test
	void garbageKeyFailsStartup() {
		assertThrows(Exception.class, () -> OidcConfig.rsaKey("-----BEGIN PRIVATE KEY-----\nAAAA\n-----END PRIVATE KEY-----"));
	}
}
