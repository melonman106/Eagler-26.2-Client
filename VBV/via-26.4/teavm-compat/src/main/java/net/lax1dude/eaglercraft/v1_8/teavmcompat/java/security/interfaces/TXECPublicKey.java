package net.lax1dude.eaglercraft.v1_8.teavmcompat.java.security.interfaces;

import java.math.BigInteger;
import java.security.PublicKey;
import java.security.spec.AlgorithmParameterSpec;

/**
 * Link-only java.security.interfaces.XECPublicKey stub. ViaVersion 5.13 uses it only when a legacy
 * server asks for encryption; the key factory throws before a real key could exist.
 */
public interface TXECPublicKey extends PublicKey {
	BigInteger getU();

	AlgorithmParameterSpec getParams();
}
