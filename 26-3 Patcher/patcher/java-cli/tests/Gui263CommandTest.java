package com.eaglercraft.patcher;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Checks the GUI command line for a 26.3 source project without opening a window. */
public final class Gui263CommandTest {
    private Gui263CommandTest() {
    }

    public static void main(String[] args) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("jar", "/tmp/client-26.3.jar");
        values.put("output", "/tmp/eagler-26.3-source");
        values.put("vineflower", "/tmp/vineflower-1.12.0.jar");
        values.put("java17", "/tmp/jdk17/bin/java");
        values.put("patchBundle", "");
        values.put("patchSha", "");
        values.put("skeleton", "");
        values.put("skeletonSha", "");
        values.put("resourceOverlay", "");
        values.put("resourceSha", "");
        values.put("externalRoot", "");

        List<String> command = GuiMain.buildCommandArguments(false, false, false, true, true, values);
        expect("create-dev".equals(command.get(0)), "create-dev is the first argument");
        expect(command.contains("--jar"), "jar is passed");
        expect(!command.contains("--patch-bundle"), "26.3 omits the 26.2 patch bundle");
        expect(!command.contains("--expected-bundle-sha256"), "26.3 omits the bundle hash");
        expect(!command.contains("--project-skeleton"), "26.3 omits the 26.2 skeleton");
        expect(!command.contains("--resource-overlay"), "26.3 omits the 26.2 overlay");
        expect(!command.contains("--java25"), "source extraction does not need Java 25");

        Map<String, String> withBundle = new LinkedHashMap<>(values);
        withBundle.put("patchBundle", "/tmp/source-patch-bundle.zip");
        withBundle.put("patchSha", "a".repeat(64));
        List<String> withBundleCommand = GuiMain.buildCommandArguments(false, false, false, true, true, withBundle);
        expect(withBundleCommand.contains("--patch-bundle"), "26.2 still passes its bundle");
        expect(withBundleCommand.contains("a".repeat(64)), "26.2 still passes its bundle hash");

        System.out.println("GUI 26.3 create-dev command: PASS");
    }

    private static void expect(boolean condition, String label) {
        if (!condition) {
            throw new AssertionError("failed: " + label);
        }
    }
}
