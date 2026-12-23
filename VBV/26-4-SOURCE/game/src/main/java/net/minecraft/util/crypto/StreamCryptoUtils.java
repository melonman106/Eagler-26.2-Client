package net.minecraft.util.crypto;

import java.security.Key;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;

public class StreamCryptoUtils {
   public static final String STREAM_ALGORITHM = "AES/CFB8/NoPadding";
   public static final String STREAM_ALGORITHM_KEY_TYPE = "AES";
   public static final int STREAM_ALGORITHM_KEY_SIZE = 128;

   public static Cipher getCipher(final int opMode, final Key key, final IvParameterSpec iv) throws CryptException {
      try {
         Cipher cip = Cipher.getInstance("AES/CFB8/NoPadding");
         cip.init(opMode, key, iv);
         return cip;
      } catch (Exception e) {
         throw new CryptException(e);
      }
   }

   public static class IVGenerator {
      private static final long MULTIPLIER = 0x5DEECE66DL;
      private static final long ADDEND = 0xBL;
      private static final long MASK = (1L << 48) - 1L;
      private long seed;

      public IVGenerator(final byte[] seed) {
         this.seed = ((long)Arrays.hashCode(seed) ^ MULTIPLIER) & MASK;
      }

      private int nextInt() {
         this.seed = (this.seed * MULTIPLIER + ADDEND) & MASK;
         return (int)(this.seed >>> 16);
      }

      public IvParameterSpec generate() {
         byte[] bytes = new byte[16];
         for (int i = 0; i < bytes.length;) {
            int rnd = this.nextInt();
            for (int n = Math.min(bytes.length - i, 4); n-- > 0; rnd >>= 8) {
               bytes[i++] = (byte)rnd;
            }
         }
         return new IvParameterSpec(bytes);
      }

      public StreamCryptoUtils.IVPair generatePair() {
         return new StreamCryptoUtils.IVPair(this.generate(), this.generate());
      }
   }

   public record IVPair(IvParameterSpec serverToClient, IvParameterSpec clientToServer) {
   }
}
