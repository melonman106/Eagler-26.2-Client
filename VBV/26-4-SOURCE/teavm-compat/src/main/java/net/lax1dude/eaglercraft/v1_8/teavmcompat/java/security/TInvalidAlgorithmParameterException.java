package net.lax1dude.eaglercraft.v1_8.teavmcompat.java.security;

import java.security.GeneralSecurityException;

/** java.security.InvalidAlgorithmParameterException — absent from teavm-classlib. */
public class TInvalidAlgorithmParameterException extends GeneralSecurityException {
	public TInvalidAlgorithmParameterException() {}
	public TInvalidAlgorithmParameterException(String message) { super(message); }
}
