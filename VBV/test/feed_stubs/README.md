Stand-ins for the few game and library types that `VBVShaderPackFeed` touches, so its logic (what the game reports for each chunk draw
and the table the page gets) can be compiled and run on a plain JVM by `run-shaderpack-core-tests.sh`. They exist only for that test:
they are never copied into the game, and `VBVShaderPack` / `VBVShaderPackJs` here replace the real classes of the same name, which need the
game and the browser.
