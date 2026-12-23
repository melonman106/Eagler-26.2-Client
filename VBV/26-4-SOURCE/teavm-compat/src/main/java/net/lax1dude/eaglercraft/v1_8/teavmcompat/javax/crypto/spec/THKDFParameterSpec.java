package net.lax1dude.eaglercraft.v1_8.teavmcompat.javax.crypto.spec;

import java.security.spec.AlgorithmParameterSpec;
import java.util.ArrayList;
import java.util.List;

/** javax.crypto.spec.HKDFParameterSpec facade for the 26.4 login handshake. */
public interface THKDFParameterSpec extends AlgorithmParameterSpec {

	static Builder ofExtract() {
		return new Builder();
	}

	final class Builder {
		private final List<byte[]> ikms = new ArrayList<>();
		private final List<byte[]> salts = new ArrayList<>();

		Builder() {}

		public Builder addIKM(byte[] ikm) {
			if (ikm != null) {
				ikms.add(ikm.clone());
			}
			return this;
		}

		public Builder addSalt(byte[] salt) {
			if (salt != null) {
				salts.add(salt.clone());
			}
			return this;
		}

		public ExtractThenExpand thenExpand(byte[] info, int length) {
			return new ExtractThenExpand(ikms, salts, info, length);
		}
	}

	final class ExtractThenExpand implements THKDFParameterSpec {
		private final List<byte[]> ikms;
		private final List<byte[]> salts;
		private final byte[] info;
		private final int length;

		ExtractThenExpand(List<byte[]> ikms, List<byte[]> salts, byte[] info, int length) {
			this.ikms = new ArrayList<>(ikms);
			this.salts = new ArrayList<>(salts);
			this.info = info == null ? new byte[0] : info.clone();
			this.length = length;
		}

		public byte[] getIkm() {
			return concat(ikms);
		}

		public byte[] getSalt() {
			return concat(salts);
		}

		public byte[] getInfo() {
			return info.clone();
		}

		public int getLength() {
			return length;
		}

		private static byte[] concat(List<byte[]> parts) {
			int total = 0;
			for (int i = 0; i < parts.size(); ++i) {
				total += parts.get(i).length;
			}
			byte[] out = new byte[total];
			int offset = 0;
			for (int i = 0; i < parts.size(); ++i) {
				byte[] p = parts.get(i);
				System.arraycopy(p, 0, out, offset, p.length);
				offset += p.length;
			}
			return out;
		}
	}
}
