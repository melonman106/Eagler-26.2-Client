package net.lax1dude.eaglercraft.v1_8.teavmcompat.java.security;

import java.security.spec.AlgorithmParameterSpec;

/**
 * java.security.PublicKey — marker interface mirror (see TKey).
 */
public interface TPublicKey extends TKey {

	AlgorithmParameterSpec getParams();

}
