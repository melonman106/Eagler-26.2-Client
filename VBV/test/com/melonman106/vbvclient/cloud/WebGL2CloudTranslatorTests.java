package com.melonman106.vbvclient.cloud;

import com.mojang.blaze3d.shaders.ShaderType;
import net.lax1dude.eaglercraft.v1_8.internal.webgl2.WebGL2ShaderTranslator;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Plain-JVM checks for the real WebGL2 shader translator, run against the injected Eagler tree (the
 * translator is upstream code, so this cannot run from a bare checkout). It proves that the stock
 * cloud shader passes through {@code WebGL2ShaderTranslator.translate}, not only through
 * {@link com.melonman106.vbvclient.VBVCloudShader}. {@code run-cloud-translator-tests.sh} builds the
 * stub {@code ShaderType} this needs.
 */
public final class WebGL2CloudTranslatorTests {
    private static int checks;
    private static int failures;

    private WebGL2CloudTranslatorTests() {}

    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.out.println("usage: WebGL2CloudTranslatorTests <rendertype_clouds.vsh>");
            System.exit(2);
        }

        String stock = Files.readString(Path.of(args[0]));
        String web = WebGL2ShaderTranslator.translate(stock, ShaderType.VERTEX);
        check(web.contains("#version 300 es"), "the translator emits GLSL ES 3.00");
        check(web.contains("precision highp isampler2D;"), "the integer sampler precision is injected");
        check(web.contains("uniform isampler2D CloudFaces;"), "CloudFaces is rewritten to a 2D integer sampler");
        check(!web.contains("isamplerBuffer"), "no buffer sampler is left in the translated shader");
        check(web.contains("texelFetch(CloudFaces, ivec2((index) & 2047, (index) >> 11), 0)"),
            "the first fetch is row-packed");
        check(web.contains("texelFetch(CloudFaces, ivec2((index + 1) & 2047, (index + 1) >> 11), 0)"),
            "the second fetch is row-packed");
        check(web.contains("texelFetch(CloudFaces, ivec2((index + 2) & 2047, (index + 2) >> 11), 0)"),
            "the third fetch is row-packed");
        check(web.contains("layout(std140) uniform CloudInfo"), "the CloudInfo block survives");
        check(web.contains("void main()"), "the shader body survives");

        String fragment = WebGL2ShaderTranslator.translate(
            "#version 330\nout vec4 fragColor;\nvoid main() { fragColor = vec4(1.0); }\n",
            ShaderType.FRAGMENT
        );
        check(fragment.contains("#version 300 es"), "fragment shaders still translate");
        check(fragment.contains("precision highp isampler2D;"), "fragment shaders get the sampler precision");

        try {
            WebGL2ShaderTranslator.translate(
                "uniform samplerBuffer Other;\nvoid main() { int a = texelFetch(Other, 0); }\n"
                    + "void use(samplerBuffer faces) { }\n",
                ShaderType.VERTEX
            );
            check(false, "an unrewritable buffer sampler is still rejected");
        } catch (IllegalArgumentException expected) {
            check(expected.getMessage() != null && expected.getMessage().contains("texture-buffer"),
                "the rejection still names texture buffers: " + expected.getMessage());
        }

        System.out.println(checks + " translator checks, " + failures + " failed");
        if (failures > 0) System.exit(1);
    }

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) {
            failures++;
            System.out.println("FAIL: " + what);
        }
    }
}
