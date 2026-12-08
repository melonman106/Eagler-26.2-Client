# Upstream provenance

- Repository: `rad:z2BWVCwcwTyoQ2veMJLb1eFpMtJDj`
- Node: `radicle.jarg.io`
- Explorer: https://radicle.network/nodes/radicle.jarg.io/rad%3Az2BWVCwcwTyoQ2veMJLb1eFpMtJDj
- Git-over-HTTP clone: `https://radicle.jarg.io/z2BWVCwcwTyoQ2veMJLb1eFpMtJDj`
- Cloned commit: `9575b46` — "Update U2 patcher inputs"
- The upstream snapshot has no LICENSE file. This fork does not relicense it;
  keep the upstream terms and the third-party notices under
  `patcher/java-cli/third_party/`, `patcher/project-skeleton/third_party/`.

## Local changes in this fork

1. `patcher/java-cli/src/main/java/com/eaglercraft/patcher/JarProfile.java`
   (new): 26.2 and 26.3 client identities, exact size/SHA checks and
   `version.json` metadata detection.
2. `Main.java`: profile detection replaces the hard-coded 26.2 constants; the
   source patch bundle is optional for 26.3; the measured 26.3 baseline can be
   pinned with `--expected-baseline-file-count` /
   `--expected-baseline-manifest-sha256`; receipts record the client version and
   `decompiled-source-ready` status.
3. `BuildMemoryBudget.java`: the decompiler heap can be raised for the larger
   26.3 source tree.
4. `PatchEngine.java`: accepts the public u2 bundle (`a8433093…`) alongside the
   Setup JAR pin (`1d7de4b8…`); both are checked by SHA-256.
5. `GuiMain.java`: **Source project** identifies the exact 26.3 JAR, skips the
   26.2 bundle/skeleton/overlay fields, and builds a bundle-free `create-dev`
   command. Web build modes remain 26.2-only. The JAR field label and readiness
   messages now mention 26.3.
6. `tools/port_263.py` (new): replays the 26.2 patch set onto 26.3 with a
   three-way merge and the `blaze3d` → `renderpearl` class map.
7. `tests/JarProfileTest.java` and `tests/Gui263CommandTest.java` (new):
   fixture-free profile/baseline and GUI-command checks, wired into
   `test-mode-contract.sh`.
8. `test.sh`: acceptance evidence now stays in the test's temporary directory
   instead of writing generated Java under `output/`.
9. `tools/build_263.py` (new): the 26.3 build driver (download → decompile →
   patch export/replay → Java 25 compile → single HTML) used by
   `.github/workflows/09-compile-eagler-263.yml` and runnable locally.
10. `README-26.3.md` and `PORT-26.3-STATUS.md` (new): usage and measured status.

Everything under `patcher/`, `wasm-toolchain/`, `GUIDE.md` and the original
`README.md` is upstream code, except for the files named above.
