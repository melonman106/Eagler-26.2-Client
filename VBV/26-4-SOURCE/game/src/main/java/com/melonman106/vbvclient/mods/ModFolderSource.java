package com.melonman106.vbvclient.mods;

/**
 * A view of the player's Mods folder as it was read just before the game started. In the game the browser read the
 * folder (it can only do that asynchronously) and this is the result; the tests use a list in memory.
 */
public interface ModFolderSource {
    /** The folder is not set up (no Storage folder chosen). Nothing is changed. */
    String OFF = "off";
    /** A folder was chosen earlier but the browser wants the player to allow it again (one click). Nothing is changed. */
    String NEEDS_PERMISSION = "needs-permission";
    /** The folder was read. */
    String READY = "ready";
    /** The folder could not be read. Nothing is changed. */
    String ERROR = "error";

    String state();

    /** The name of the chosen Storage folder, for messages. */
    String folderName();

    /** Why the folder could not be read, or an empty string. */
    String error();

    /** The number of files found directly inside the Mods folder. */
    int count();

    String name(int index);

    long size(int index);

    /** The file's last-modified time in milliseconds. */
    long modified(int index);

    /** True when the file is over the size limit and its bytes were not read. */
    boolean tooBig(int index);

    /** The file's bytes, or null when they were not read. */
    byte[] bytes(int index);
}
