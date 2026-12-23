/*
 * Copyright (c) 2024 lax1dude. All Rights Reserved.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS" AND
 * ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED
 * WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE DISCLAIMED.
 * IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE LIABLE FOR ANY DIRECT,
 * INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT
 * NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR
 * PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY,
 * WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE)
 * ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE
 * POSSIBILITY OF SUCH DAMAGE.
 *
 */

package net.lax1dude.eaglercraft.v1_8.internal.teavm;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import org.teavm.jso.browser.Window;

import net.lax1dude.eaglercraft.v1_8.internal.PlatformRuntime;
import net.lax1dude.eaglercraft.v1_8.internal.RuntimeInitializationFailureException;
import net.lax1dude.eaglercraft.v1_8.log4j.LogManager;
import net.lax1dude.eaglercraft.v1_8.log4j.Logger;
import net.lax1dude.eaglercraft.v1_8.sp.server.export.EPKDecompiler;

/**
 * Upstream: EaglercraftX-1.8-workspace-master src/teavm EPKDownloadHelper.
 *
 * 26.2 adaptation: the upstream flow downloaded an {@code ArrayBuffer} and fed it
 * to the teavm-only EPKLoader (com.jcraft.jzlib). Here we download the EPK as a
 * {@code byte[]} via {@link PlatformRuntime#downloadRemoteURIByteArray} and
 * decompress with :platform's {@link EPKDecompiler} (which rides EaglerZLIB /
 * java.util.zip) — the "EPK machinery in :platform" the toolchain map calls for.
 * The retry/cache-bust loop and version check are kept faithfully; the Base64
 * localStorage "epkInvalidFlag" persistence optimization is deferred.
 * // TODO(3.6): persist epkInvalidFlag across reloads (net.lax1dude...Base64)
 */
public class EPKDownloadHelper {

	private static final Logger logger = LogManager.getLogger("BrowserRuntime");

	public static void downloadEPKFilesOfVersion(EPKFileEntry[] epkFiles, String expectedVersionIdentifier,
			Map<String, byte[]> loadedFiles) {
		boolean epkInvalidFlag = false;
		attempt_loop: for(int a = 0; a < 3; ++a) {
			if(a == 1 && !PlatformRuntime.hasFetchSupportTeaVM()) continue;
			loadedFiles.clear();
			boolean canBeInvalid = expectedVersionIdentifier != null;
			for(int i = 0; i < epkFiles.length; ++i) {
				boolean noCache = false;
				String url = null;
				switch(a) {
				case 0:
					url = epkFiles[i].url;
					noCache = false;
					break;
				case 1:
					logger.warn("Failed to download one or more correct/valid files, attempting to bypass the browser's cache...");
					url = epkFiles[i].url;
					noCache = true;
					break;
				case 2:
					logger.warn("Failed to download one or more correct/valid files, attempting to bypass the server's cache...");
					url = injectCacheInvalidationHack(epkFiles[i].url, expectedVersionIdentifier);
					noCache = true;
					break;
				}
				boolean b = url.startsWith("data:");
				boolean c = !b && !url.startsWith("blob:");
				String toCheck = url.indexOf("://") != -1 ? url : PlatformRuntime.win.getLocation().getFullURL();
				boolean canBeCorrupt = c && (a < 1 || toCheck.startsWith("http:") || toCheck.startsWith("https:"));
				canBeInvalid &= c;
				String logURL = b ? "<data: " + url.length() + " chars>" : url;

				logger.info("Downloading: {}", logURL);

				byte[] epkFileData = PlatformRuntime.downloadRemoteURIByteArray(url, !noCache);

				if(epkFileData == null) {
					if(a < 2 && canBeCorrupt) {
						logger.error("Could not download EPK file \"{}\"", logURL);
						continue attempt_loop;
					}else {
						throw new RuntimeInitializationFailureException("Could not download EPK file \"" + logURL + "\"");
					}
				}

				logger.info("Decompressing: {}", logURL);

				try {
					loadEPK(epkFileData, epkFiles[i].path, loadedFiles);
				}catch(Throwable t) {
					if(a < 2 && canBeCorrupt) {
						logger.error("Could not extract EPK file \"{}\"", logURL);
						continue attempt_loop;
					}else {
						throw new RuntimeInitializationFailureException("Could not extract EPK file \"" + logURL + "\"", t);
					}
				}
			}
			if(canBeInvalid) {
				byte[] dat = loadedFiles.get("EPKVersionIdentifier.txt");
				if(dat != null) {
					String epkStr = (new String(dat, StandardCharsets.UTF_8)).trim();
					if(expectedVersionIdentifier.equals(epkStr)) {
						epkInvalidFlag = false;
						break;
					}
					logger.error("EPK version identifier \"{}\" does not match the expected identifier \"{}\"", epkStr, expectedVersionIdentifier);
				}else {
					logger.error("Version identifier file is missing from the EPK, expecting \"{}\"", expectedVersionIdentifier);
				}
				if(a < 2) {
					continue;
				}else {
					logger.error("Nothing we can do about this, ignoring the invalid EPK version and setting invalid flag to true");
					epkInvalidFlag = true;
				}
			}else {
				epkInvalidFlag = false;
				break;
			}
		}
		if(epkInvalidFlag) {
			logger.warn("EPK version could not be validated; continuing anyway (invalid flag set)");
		}
	}

	private static void loadEPK(byte[] epkFileData, String path, Map<String, byte[]> loadedFiles) throws Exception {
		if(path == null) {
			path = "";
		}
		if(path.length() > 0 && !path.endsWith("/")) {
			path = path + "/";
		}
		EPKDecompiler dec = new EPKDecompiler(epkFileData);
		// VBV_EPK_YIELD: the whole pack is one compressed stream, so this loop used to inflate
		// every asset without letting the page repaint once. On a slow machine that is seconds
		// of a locked-up tab with a boot splash that cannot move.
		int vbvTotal = dec.getNumFiles();
		int vbvRead = 0;
		long vbvStarted = System.currentTimeMillis();
		long vbvYieldAt = vbvStarted + VBV_EPK_START_AFTER_MS;
		try {
			EPKDecompiler.FileEntry ent;
			while((ent = dec.readFile()) != null) {
				if("FILE".equals(ent.type)) {
					loadedFiles.put(path + ent.name, ent.data);
				}
				++vbvRead;
				if((vbvRead & 31) == 0) {
					long vbvNow = System.currentTimeMillis();
					if(vbvNow >= vbvYieldAt) {
						vbvYieldAt = vbvNow + VBV_EPK_SLICE_MS;
						vbvUnpackProgress(vbvRead, vbvTotal);
						PlatformRuntime.sleep(0);
					}
				}
			}
		}finally {
			dec.close();
		}
		if(vbvRead > 0) {
			logger.info("Unpacked {} assets in {} ms", Integer.valueOf(vbvRead),
					Long.valueOf(System.currentTimeMillis() - vbvStarted));
		}
	}

	/** Slice length for the unpack loop: work for this long, then let the page paint. */
	private static final int VBV_EPK_SLICE_MS = 24;
	/** Only start slicing once the unpack is clearly slow, so fast machines pay nothing. */
	private static final long VBV_EPK_START_AFTER_MS = 1500L;

	/**
	 * Moves the boot splash through the unpack. The splash sits at 30 % when the download
	 * starts and at 65 % once the assets are in, so the unpack fills that gap.
	 */
	private static void vbvUnpackProgress(int read, int total) {
		int percent = total > 0 ? (int) (((long) read * 100L) / (long) total) : -1;
		if(percent < 0) {
			vbvBootStage(45, "Unpacking assets...");
		}else {
			vbvBootStage(30 + (percent * 35) / 100, "Unpacking assets " + percent + "%");
		}
	}

	/** The same boot-splash hook ClientMain uses, and a no-op once the splash has handed off. */
	@org.teavm.jso.JSBody(params = { "pct", "text" }, script =
			"try { if(typeof window.__eaglerBoot === 'function') window.__eaglerBoot(pct, text); } catch(e) {}")
	private static native void vbvBootStage(int pct, String text);

	private static String injectCacheInvalidationHack(String url, String cacheFixStr) {
		if(cacheFixStr != null) {
			cacheFixStr = Window.encodeURIComponent(cacheFixStr);
		}else {
			cacheFixStr = "t" + System.currentTimeMillis();
		}
		String toCheck = url.indexOf("://") != -1 ? url : PlatformRuntime.win.getLocation().getFullURL();
		if(toCheck.startsWith("http:") || toCheck.startsWith("https:")) {
			int i = url.indexOf('?');
			if(i == url.length() - 1) {
				return url + "eaglerCacheFix=" + cacheFixStr;
			}else if(i != -1) {
				String s = url.substring(i + 1);
				if(!s.startsWith("&") && !s.startsWith("#")) {
					s = "&" + s;
				}
				return url.substring(0, i + 1) + "eaglerCacheFix=" + cacheFixStr + s;
			}else {
				i = url.indexOf('#');
				if(i != -1) {
					return url.substring(0, i) + "?eaglerCacheFix=" + cacheFixStr + url.substring(i);
				}else {
					return url + "?eaglerCacheFix=" + cacheFixStr;
				}
			}
		}else {
			return url;
		}
	}

}
