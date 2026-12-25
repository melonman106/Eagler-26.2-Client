package net.lax1dude.eaglercraft.v1_8.teavmcompat.java.util.concurrent;

/**
 * java.util.concurrent.RecursiveAction for the single-threaded browser runtime (inline execution).
 * ViaVersion's bundled fastutil sorting helpers extend this class.
 */
public abstract class TRecursiveAction extends TForkJoinTask<Void> {

	protected abstract void compute();

	@Override
	protected final boolean exec() {
		compute();
		return true;
	}
}
