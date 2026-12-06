package com.melonman106.vbvclient.cloud;

import com.melonman106.vbvclient.VBVCloudShader;

/**
 * Plain-JVM checks for the WebGL2 cloud-shader rewrite. It uses no game classes, so it runs without the
 * Minecraft tree: {@code VBV/test/run-cloud-web-tests.sh}.
 */
public final class CloudShaderTests {
    private static int checks;
    private static int failures;

    private CloudShaderTests() {}

    public static void main(String[] args) {
        stockShader();
        packVariants();
        otherBufferSamplers();
        expressions();
        commentsAndNonDeclarations();
        unchanged();
        System.out.println(checks + " checks, " + failures + " failed");
        if (failures > 0) System.exit(1);
    }

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) {
            failures++;
            System.out.println("FAIL: " + what);
        }
    }

    private static void stockShader() {
        // The shape of the real 26.2 shader: an integer buffer and three integer fetches.
        String stock = "#version 330\n\nuniform isamplerBuffer CloudFaces;\n\n"
            + "void main() {\n"
            + "    int index = (gl_VertexID / 4) * 3;\n"
            + "    int cellX = texelFetch(CloudFaces, index).r;\n"
            + "    int cellZ = texelFetch(CloudFaces, index + 1).r;\n"
            + "    int dirAndFlags = texelFetch(CloudFaces, index + 2).r;\n"
            + "}\n";
        String web = VBVCloudShader.forWebGl2(stock);
        check(VBVCloudShader.CLOUD_FACES_TEXTURE_WIDTH == 2048, "the texture width is 2048");
        check(!web.contains("samplerBuffer"), "the stock buffer sampler is gone: " + web);
        check(web.contains("uniform isampler2D CloudFaces;"), "the declaration becomes isampler2D");
        check(web.contains("#version 330"), "the version line is untouched");
        check(web.contains(".r;"), "the integer .r swizzles survive");
        check(web.contains("texelFetch(CloudFaces, ivec2((index) & 2047, (index) >> 11), 0)"), "the first fetch is row-packed");
        check(web.contains("texelFetch(CloudFaces, ivec2((index + 1) & 2047, (index + 1) >> 11), 0)"), "the second fetch is row-packed");
        check(web.contains("texelFetch(CloudFaces, ivec2((index + 2) & 2047, (index + 2) >> 11), 0)"), "the third fetch is row-packed");
        check(VBVCloudShader.forWebGl2(web).equals(web), "the rewrite is idempotent");
    }

    private static void packVariants() {
        String highp = "#version 330\nuniform highp isamplerBuffer CloudFaces;\n"
            + "void main() { int a = texelFetch ( CloudFaces , index * 3 ).r; }\n";
        String web = VBVCloudShader.forWebGl2(highp);
        check(web.contains("uniform highp isampler2D CloudFaces;"), "a highp isamplerBuffer declaration is rewritten");
        check(web.contains("texelFetch(CloudFaces, ivec2((index * 3) & 2047, (index * 3) >> 11), 0)"),
            "a spaced fetch call is rewritten: " + web);

        String stock = "uniform samplerBuffer CloudFaces;\nvoid main() { int a = texelFetch(CloudFaces, index).r; }\n";
        String withoutVersion = VBVCloudShader.forWebGl2(stock);
        check(withoutVersion.contains("uniform isampler2D CloudFaces;"), "no version line is needed");
        check(withoutVersion.contains(".r;"), "a float-typed pack declaration still keeps its .r");
    }

    private static void otherBufferSamplers() {
        String other = "uniform samplerBuffer Other;\nvoid main() { int a = texelFetch(Other, index).r; }\n";
        check(VBVCloudShader.forWebGl2(other).equals(other),
            "a non-cloud buffer sampler is left for the translator to reject");
        String mixed = "uniform isamplerBuffer CloudFaces;\nuniform isamplerBuffer Other;\n"
            + "void main() { int a = texelFetch(CloudFaces, index).r; int b = texelFetch(Other, index).r; }\n";
        check(VBVCloudShader.forWebGl2(mixed).equals(mixed),
            "a shader mixing CloudFaces with another buffer sampler is left alone");
    }

    private static void expressions() {
        String nested = "uniform samplerBuffer CloudFaces;\n"
            + "void main() { int a = texelFetch(CloudFaces, index * 2 + (row + 1)); }\n";
        String web = VBVCloudShader.forWebGl2(nested);
        check(web.contains("texelFetch(CloudFaces, ivec2((index * 2 + (row + 1)) & 2047, (index * 2 + (row + 1)) >> 11), 0)"),
            "a nested index expression keeps its parentheses: " + web);
    }

    private static void commentsAndNonDeclarations() {
        String commented = "uniform samplerBuffer CloudFaces;\n"
            + "// texelFetch(CloudFaces, index)\n"
            + "/* texelFetch(CloudFaces, index + 1) */\n"
            + "void main() { int a = texelFetch(CloudFaces, index); }\n";
        String web = VBVCloudShader.forWebGl2(commented);
        check(web.contains("// texelFetch(CloudFaces, index)\n"), "a fetch in a line comment is not touched");
        check(web.contains("/* texelFetch(CloudFaces, index + 1) */"), "a fetch in a block comment is not touched");
        check(web.contains("texelFetch(CloudFaces, ivec2((index) & 2047, (index) >> 11), 0)"), "the real fetch is rewritten");

        String parameter = "void use(samplerBuffer faces) { }\n";
        check(VBVCloudShader.forWebGl2(parameter).equals(parameter),
            "a non-uniform buffer sampler is left for the translator to reject");
    }

    private static void unchanged() {
        String plain = "#version 330\nuniform sampler2D Sampler0;\nvoid main() { vec4 c = texture(Sampler0, vec2(0.5)); }\n";
        check(VBVCloudShader.forWebGl2(plain).equals(plain), "a shader without buffer samplers is unchanged");
        String nothing = "void main() { }\n";
        check(VBVCloudShader.forWebGl2(nothing) == nothing, "a null-free shader is returned as the same object");
        check(VBVCloudShader.forWebGl2(null) == null, "null is passed through");
    }
}
