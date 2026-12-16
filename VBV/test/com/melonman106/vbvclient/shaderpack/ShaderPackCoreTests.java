package com.melonman106.vbvclient.shaderpack;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Plain-JVM checks for the shader pack reader: zip, #if expressions, conditional lines, includes, options, properties, id
 * lists, program lookup and program info. The pack used here is made up for the test. With {@code -Dvbv.shaderpack=<zip>}
 * the same code is also run over a real pack, which only has to read without problems (nothing from it is stored).
 */
public final class ShaderPackCoreTests {
    private static int checks;
    private static int failures;

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) {
            failures++;
            System.out.println("FAIL: " + what);
        }
    }

    public static void main(String[] args) throws Exception {
        expressions();
        conditionals();
        includes();
        options();
        properties();
        idMaps();
        lookup();
        info();
        zips();
        facade();
        realPack();
        System.out.println(checks + " checks, " + failures + " failed");
        if (failures > 0) System.exit(1);
    }

    // ---- helpers ----

    private static Map<String, String> macros(String... pairs) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) m.put(pairs[i], pairs[i + 1]);
        return m;
    }

    private static long eval(String expr, Map<String, String> m) throws Exception {
        return CondExpr.eval(expr, m);
    }

    private static boolean bad(String expr, Map<String, String> m) {
        try {
            CondExpr.eval(expr, m);
            return false;
        } catch (CondExpr.Bad e) {
            return true;
        }
    }

    private static boolean has(List<String> list, String part) {
        for (String s : list) if (s.contains(part)) return true;
        return false;
    }

    private static String[] lines(String s) {
        return s.split("\n", -1);
    }

    // ---- #if expressions ----

    private static void expressions() throws Exception {
        Map<String, String> none = macros();
        check(eval("1 + 2 * 3", none) == 7, "multiplication binds tighter than addition");
        check(eval("(1 + 2) * 3", none) == 9, "parentheses");
        check(eval("10 - 4 - 3", none) == 3, "subtraction goes left to right");
        check(eval("7 / 2", none) == 3 && eval("-7 / 2", none) == -3 && eval("7 % 4", none) == 3, "integer division and remainder as in C");
        check(eval("1 << 4", none) == 16 && eval("256 >> 2", none) == 64, "shifts");
        check(eval("1 + 1 << 2", none) == 8, "shift is lower than addition");
        check(eval("2 < 3", none) == 1 && eval("3 <= 3", none) == 1 && eval("4 > 5", none) == 0 && eval("5 >= 6", none) == 0, "comparisons");
        check(eval("2 == 2", none) == 1 && eval("2 != 2", none) == 0, "equality");
        check(eval("1 < 2 == 1", none) == 1, "relational is higher than equality");
        check(eval("6 & 3", none) == 2 && eval("6 | 3", none) == 7 && eval("6 ^ 3", none) == 5 && eval("~0", none) == -1, "bit operators");
        check(eval("1 | 2 & 4", none) == 1, "& is higher than |");
        check(eval("1 && 0", none) == 0 && eval("1 || 0", none) == 1 && eval("!5", none) == 0 && eval("!0", none) == 1, "logic");
        check(eval("1 || 0 && 0", none) == 1, "&& is higher than ||");
        check(eval("2 & 1 && 1", none) == 0, "& is not &&");
        check(eval("1 ? 10 : 20", none) == 10 && eval("0 ? 10 : 20", none) == 20 && eval("1 ? 2 : 0 ? 3 : 4", none) == 2, "?:");
        check(eval("-3 + +5", none) == 2 && eval("- -4", none) == 4, "unary signs");
        check(eval("0x10", none) == 16 && eval("0XfF", none) == 255 && eval("010", none) == 8 && eval("12u", none) == 12 && eval("5L", none) == 5, "hex, octal and suffixes");

        Map<String, String> m = macros("A", "3", "B", "(A + 1)", "EMPTY", "", "SW", "", "NEG", "-1");
        check(eval("A", m) == 3 && eval("B * 2", m) == 8 && eval("NEG < 0", m) == 1, "macros are read as expressions");
        check(eval("MISSING", m) == 0 && eval("MISSING == 0", m) == 1, "a name that is not a macro is 0");
        check(eval("defined SW", m) == 1 && eval("defined(SW)", m) == 1 && eval("defined ( SW )", m) == 1 && eval("defined NOPE", m) == 0 && eval("!defined NOPE", m) == 1, "defined in both forms");
        check(eval("defined SW && A == 3", m) == 1, "defined inside a longer expression");
        check(eval("defined EMPTY", m) == 1, "a macro with no value is still defined");
        check(bad("EMPTY", m) && bad("EMPTY + 1", m), "using a macro with no value as a number is an error");
        check(bad("1.5", none) && bad("1 + 2.0", none) && bad("1e3", none), "a decimal number in #if is an error");
        check(bad("", none) && bad("   ", none) && bad("1 +", none) && bad("(1", none) && bad("1)", none) && bad("1 2", none) && bad("@", none) && bad("0x", none) && bad("12abc", none), "malformed expressions are errors");
        check(bad("1 / 0", none) && bad("1 % 0", none), "division by zero is an error when it is evaluated");
        check(eval("0 && 1 / 0", none) == 0 && eval("1 || 1 / 0", none) == 1 && eval("1 ? 5 : 1 / 0", none) == 5 && eval("0 ? 1 / 0 : 5", none) == 5, "division by zero in a branch that is not used is fine");
        check(bad("F(1)", macros("F", "2")) && bad("F (1)", none), "a macro with arguments is an error");
        check(eval("0 && F(1)", none) == 0, "...unless it is not evaluated");
        check(bad("defined", none) && bad("defined(", none) && bad("defined(1)", none), "defined needs a name");
        check(bad("R", macros("R", "R + 1")) && bad("X", macros("X", "Y", "Y", "X")), "a macro that refers to itself is an error, not a loop");
        check(eval("1 /* two */ + 2 // three", none) == 3, "comments are ignored");
        check(eval("A /* c */", m) == 3, "comment after a name");
        check(CondExpr.isTrue("A == 3", m) && !CondExpr.isTrue("A == 4", m), "isTrue");
        String longExpr = "1" + " + 1".repeat(2000);
        check(bad(longExpr, none), "an expression over the length limit is refused");
    }

    // ---- conditional lines ----

    private static void conditionals() {
        String text = String.join("\n",
            "# a comment",
            "#if A == 1",
            "one",
            "#elif A == 2",
            "two",
            "#else",
            "other",
            "#endif",
            "tail");
        Conditionals.Result r = Conditionals.process(text, macros("A", "2"), false);
        check(lines(r.text).length == lines(text).length, "the number of lines does not change");
        check(r.text.contains("two") && !r.text.contains("one") && !r.text.contains("other") && r.text.contains("tail"), "#elif branch is taken");
        check(!r.text.contains("comment") && !r.text.contains("#if"), "properties mode drops comments and directive lines");
        check(Conditionals.process(text, macros("A", "1"), false).text.contains("one"), "#if branch is taken");
        r = Conditionals.process(text, macros(), false);
        check(r.text.contains("other") && !r.text.contains("one") && !r.text.contains("two"), "no macro: the #else branch");
        check(r.problems.isEmpty(), "no problems for a clean text");

        r = Conditionals.process("#ifdef X\na\n#else\nb\n#endif\n#ifndef X\nc\n#endif", macros("X", ""), false);
        check(r.text.contains("a") && !r.text.contains("b") && !r.text.contains("c"), "#ifdef and #ifndef");

        r = Conditionals.process("#if 1\n#if 0\nin0\n#elif 1\nin1\n#else\nin2\n#endif\n#else\nout\n#endif", macros(), false);
        check(r.text.contains("in1") && !r.text.contains("in0") && !r.text.contains("in2") && !r.text.contains("out"), "nesting; only one branch of an #if is taken");
        r = Conditionals.process("#if 0\n#if 1\nnever\n#else\nnever2\n#endif\n#endif", macros(), false);
        check(!r.text.contains("never"), "nothing inside an inactive branch is taken, whatever its own conditions say");
        r = Conditionals.process("#if 1\nA\n#elif 1\nB\n#elif 1\nC\n#endif", macros(), false);
        check(r.text.contains("A") && !r.text.contains("B") && !r.text.contains("C"), "only the first true #elif counts");
        r = Conditionals.process("#if 0\nx\n#elif 1 / 0\ny\n#endif", macros(), false);
        check(!r.problems.isEmpty(), "an #elif that is evaluated and fails is a problem");
        r = Conditionals.process("#if 1\nx\n#elif 1 / 0\ny\n#endif", macros(), false);
        check(r.problems.isEmpty(), "an #elif after a taken branch is not evaluated");

        r = Conditionals.process("#define N 3\n#if N == 3\nyes\n#endif\n#undef N\n#ifdef N\nno\n#endif", macros(), false);
        check(r.text.contains("yes") && !r.text.contains("no") && !r.macros.containsKey("N"), "#define and #undef while running");
        r = Conditionals.process("#if 0\n#define Q 1\n#endif", macros(), false);
        check(!r.macros.containsKey("Q"), "a #define in an inactive branch does nothing");
        check(Conditionals.process("#define V 7 // seven\n", macros(), false).macros.get("V").equals("7"), "a comment after a #define value is not part of it");
        check(Conditionals.process("#define M(x) x\n#ifdef M\nyes\n#endif", macros(), false).text.contains("yes"), "a macro with arguments is defined");
        r = Conditionals.process("#define M(x) x\n#if M(1)\nyes\n#endif", macros(), false);
        check(!r.text.contains("yes") && has(r.problems, "arguments"), "using a macro with arguments in #if is a problem and false");

        r = Conditionals.process("#if A ==\nx\n#endif", macros(), false);
        check(!r.text.contains("x") && r.problems.size() == 1, "a bad #if is a problem and false; the text goes on");
        check(!Conditionals.process("#endif", macros(), false).problems.isEmpty(), "#endif without #if");
        check(!Conditionals.process("#else", macros(), false).problems.isEmpty(), "#else without #if");
        check(!Conditionals.process("#elif 1", macros(), false).problems.isEmpty(), "#elif without #if");
        check(!Conditionals.process("#if 1\nx", macros(), false).problems.isEmpty(), "#if without #endif");
        check(!Conditionals.process("#if 1\n#else\n#else\n#endif", macros(), false).problems.isEmpty(), "two #else");

        String glsl = "#version 130\n#extension GL_ARB_foo : enable\n#define X 1\n#if X\ncode;\n#else\nnot;\n#endif\n#pragma once";
        r = Conditionals.process(glsl, macros(), true);
        check(r.text.contains("#version 130") && r.text.contains("#extension") && r.text.contains("#define X 1") && r.text.contains("#pragma once"), "shader mode keeps the other directives");
        check(r.text.contains("code;") && !r.text.contains("not;") && !r.text.contains("#if") && !r.text.contains("#endif"), "shader mode still decides the conditionals");

        r = Conditionals.process("/* a\n#if 0\nstill comment */\nafter", macros(), true);
        check(r.problems.isEmpty() && r.text.contains("after"), "a directive inside a block comment is not a directive");
        r = Conditionals.process("#define LONG 1 \\\n#if 0\nnext\n#if 1", macros(), true);
        check(r.problems.size() == 1, "the line after a backslash is not read as a directive");
        r = Conditionals.process("  #  if  1  \n  x \r\n#  endif", macros(), false);
        check(r.problems.isEmpty() && r.text.contains("x"), "spaces around the # and CRLF");
    }

    // ---- includes ----

    private static void includes() {
        PackSource.Memory f = new PackSource.Memory()
            .put("main.fsh", "start\n#include \"/lib/a.glsl\"\nmiddle\n#include \"lib/b.glsl\"\nend")
            .put("lib/a.glsl", "A1\n#include \"sub/c.glsl\"\nA2")
            .put("lib/b.glsl", "B1")
            .put("lib/sub/c.glsl", "C1\n#include \"../b.glsl\"\nC2")
            .put("world0/x.fsh", "#include \"../lib/b.glsl\"\n#include \"y.glsl\"")
            .put("world0/y.glsl", "Y");
        ShaderIncludes.Expanded e = ShaderIncludes.expand(f, "main.fsh");
        check(e.problems.isEmpty(), "includes: no problems for a clean pack: " + e.problems);
        check(e.text.equals("start\nA1\nC1\nB1\nC2\nA2\nmiddle\nB1\nend\n"), "includes are put in place, absolute and relative paths and ..: " + e.text.replace("\n", "|"));
        check(e.files.equals(List.of("main.fsh", "lib/a.glsl", "lib/sub/c.glsl", "lib/b.glsl")), "the files used, entry first: " + e.files);
        check(e.map.lines() == 9, "the source map has a line for each output line");
        check("main.fsh".equals(e.map.file(1)) && e.map.line(1) == 1, "source map: first line");
        check("lib/a.glsl".equals(e.map.file(2)) && e.map.line(2) == 1, "source map: a line from an include");
        check("lib/sub/c.glsl".equals(e.map.file(3)) && e.map.line(3) == 1, "source map: a nested include");
        check("lib/b.glsl".equals(e.map.file(4)) && "lib/sub/c.glsl:3".equals(e.map.describe(5)), "source map: a line after a nested include goes back to the includer: " + e.map.describe(5));
        check("main.fsh:5".equals(e.map.describe(9)) && e.map.file(0) == null && e.map.file(10) == null && e.map.line(99) == 0, "source map: after the includes, and out of range");
        e = ShaderIncludes.expand(f, "world0/x.fsh");
        check(e.problems.isEmpty() && e.text.equals("B1\nY\n"), "a relative include next to the file, and .. out of its folder");

        f.put("miss.fsh", "a\n#include \"/nope.glsl\"\nb");
        e = ShaderIncludes.expand(f, "miss.fsh");
        check(e.text.equals("a\nb\n") && e.problems.size() == 1 && e.problems.get(0).contains("miss.fsh:2") && e.problems.get(0).contains("nope.glsl"), "a missing include is a problem; the rest still expands: " + e.problems);
        f.put("cyc1.glsl", "1\n#include \"/cyc2.glsl\"").put("cyc2.glsl", "2\n#include \"/cyc1.glsl\"");
        e = ShaderIncludes.expand(f, "cyc1.glsl");
        check(e.text.equals("1\n2\n") && has(e.problems, "includes itself"), "a cycle is cut and reported: " + e.problems);
        for (int i = 0; i < 20; i++) f.put("deep" + i + ".glsl", "d" + i + "\n#include \"/deep" + (i + 1) + ".glsl\"");
        e = ShaderIncludes.expand(f, "deep0.glsl");
        check(has(e.problems, "nest deeper") && e.text.startsWith("d0\nd1\n"), "includes nested too deep are cut and reported");
        f.put("rep.fsh", "#include \"/lib/b.glsl\"\n#include \"/lib/b.glsl\"");
        check(ShaderIncludes.expand(f, "rep.fsh").text.equals("B1\nB1\n"), "the same file may be included twice (its own guard decides)");
        f.put("bad.fsh", "#include \"../../x\"\n#include \"\"\n#include nothing\n#includex \"/lib/b.glsl\"\n# include   \"/lib/b.glsl\"  // c");
        e = ShaderIncludes.expand(f, "bad.fsh");
        check(e.problems.size() == 2 && e.text.contains("#include nothing") && e.text.contains("#includex") && e.text.endsWith("B1\n"), "bad paths are reported; other lines that only look like an include are left alone: " + e.problems);
        f.put("inactive.fsh", "#if 0\n#include \"/lib/b.glsl\"\n#endif");
        check(ShaderIncludes.expand(f, "inactive.fsh").text.contains("B1"), "includes are expanded as text, even inside #if");
        check(ShaderIncludes.expand(f, "nofile.fsh").problems.size() == 1, "a missing entry file is a problem");
        f.put("crlf.fsh", "﻿a\r\n#include \"/lib/b.glsl\"\r\nz");
        check(ShaderIncludes.expand(f, "crlf.fsh").text.equals("a\nB1\nz\n"), "BOM and CRLF");
        PackSource.Memory big = new PackSource.Memory().put("big.glsl", "x".repeat(1024 * 1024));
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < 8; i++) many.append("#include \"/big.glsl\"\n");
        big.put("all.fsh", many.toString());
        e = ShaderIncludes.expand(big, "all.fsh");
        check(has(e.problems, "larger than") && e.text.length() < 6 * 1024 * 1024, "the expanded text has a size limit");
    }

    // ---- options ----

    private static final String OPTS = String.join("\n",
        "#ifndef OPTS_GLSL",
        "#define OPTS_GLSL",
        "#define QUALITY 2 // Quality [1 2 3]",
        "#define EXTRA // Extra things",
        "//#define NIGHT //Night mode",
        "# define SPACED // spaced",
        "#define REFRES 256 //[128 256 512]",
        "#define SHADOW_RES 2048 //Resolution [1024 4096]",
        "#define FIXED 5 // no list here",
        "#define NOTLIST 3 // no brackets here",
        "const float shadowDistance = 128.0; //[64.0 128.0 192.0]",
        "const int shadowMapResolution = 2048;",
        "const bool flag = true; // [true false]",
        "#endif",
        "#ifndef OTHER_GUARD",
        "#define OTHER_GUARD",
        "#endif");

    private static ShaderOptions mini() {
        return ShaderOptions.discover(new PackSource.Memory()
            .put("lib/opts.glsl", OPTS)
            .put("lang/skip.glsl", "#define IN_LANG // not an option")
            .put("readme.txt", "#define IN_TXT")
            .put("z.fsh", "#define EXTRA // again, the same"));
    }

    private static void options() {
        ShaderOptions o = mini();
        check(o.problems().isEmpty(), "options: no problems: " + o.problems());
        check(o.has("QUALITY") && o.get("QUALITY").kind == ShaderOptions.Kind.VALUE && o.get("QUALITY").defaultValue.equals("2") && o.get("QUALITY").values.equals(List.of("1", "2", "3")), "a choice: default from the line, values from the brackets");
        check(o.get("QUALITY").comment.equals("Quality"), "the comment without the list is the tooltip: " + o.get("QUALITY").comment);
        check(o.get("EXTRA").kind == ShaderOptions.Kind.TOGGLE && o.get("EXTRA").defaultValue.equals("true") && o.get("EXTRA").comment.equals("Extra things"), "a switch that is on");
        check(o.get("NIGHT").kind == ShaderOptions.Kind.TOGGLE && o.get("NIGHT").defaultValue.equals("false"), "a switch that is off");
        check(o.has("SPACED") && o.get("SPACED").defaultValue.equals("true"), "a space between # and define");
        check(o.get("SHADOW_RES").values.equals(List.of("2048", "1024", "4096")), "the default is added to the list when it is missing: " + o.get("SHADOW_RES").values);
        check(!o.has("FIXED") && !o.has("NOTLIST"), "a #define with a value and no list is not an option");
        check(!o.has("OPTS_GLSL") && !o.has("OTHER_GUARD"), "an include guard is not a switch");
        check(!o.has("IN_LANG") && !o.has("IN_TXT"), "only shader files outside lang/ are read");
        check(o.get("shadowDistance").kind == ShaderOptions.Kind.CONST && o.get("shadowDistance").constType.equals("float") && o.get("shadowDistance").defaultValue.equals("128.0"), "a constant with a list is an option");
        check(!o.has("shadowMapResolution") && o.has("flag") && o.get("flag").constType.equals("bool"), "a constant without a list is hidden; one with a list is an option");
        check(o.promoteConst("shadowMapResolution") && o.has("shadowMapResolution") && o.get("shadowMapResolution").values.isEmpty(), "a hidden constant can be made an option that takes any number");
        check(!o.promoteConst("shadowMapResolution") && !o.promoteConst("nothing"), "...once, and only a constant");
        check(o.all().size() == 9, "option count: " + o.all().keySet());

        // values
        check(o.value("QUALITY").equals("2") && o.isOn("EXTRA") && !o.isOn("NIGHT") && o.value("nothing") == null, "current values are the defaults");
        check(o.set("QUALITY", "3") && o.value("QUALITY").equals("3") && o.overrides().equals(macros("QUALITY", "3")), "set a choice");
        check(!o.set("QUALITY", "4") && o.value("QUALITY").equals("3"), "a value that is not in the list is refused and changes nothing");
        check(o.set("QUALITY", "2") && o.overrides().isEmpty(), "back to the default: nothing to save");
        check(o.set("NIGHT", "true") && o.isOn("NIGHT") && !o.set("NIGHT", "maybe") && o.set("EXTRA", "false") && !o.isOn("EXTRA"), "switches take true and false");
        check(!o.set("nothing", "1") && !o.set("QUALITY", null), "unknown name, null value");
        check(o.set("shadowMapResolution", "1024") && o.set("shadowMapResolution", " 3000 ") && o.value("shadowMapResolution").equals("3000") && !o.set("shadowMapResolution", "big") && !o.set("shadowMapResolution", "NaN") && !o.set("shadowMapResolution", ""), "a constant without a list takes any number");
        o.reset();
        check(o.overrides().isEmpty() && o.isOn("EXTRA"), "reset");

        Map<String, String> saved = macros("QUALITY", "1", "GONE", "x", "REFRES", "999", "NIGHT", "true");
        check(o.load(saved) == 2 && o.value("QUALITY").equals("1") && o.isOn("NIGHT") && o.value("REFRES").equals("256"), "load applies what fits and counts the rest");
        Map<String, String> m = o.macros();
        check(m.get("QUALITY").equals("1") && m.get("REFRES").equals("256") && m.containsKey("NIGHT") && m.get("NIGHT").isEmpty() && m.containsKey("EXTRA") && !m.containsKey("shadowDistance"), "macros: switches that are on with no value, choices with their value, constants never");
        o.set("EXTRA", "false");
        check(!o.macros().containsKey("EXTRA"), "a switch that is off is not defined");

        // constants are changed by rewriting the line
        o.reset();
        o.set("shadowDistance", "192.0");
        String src = "a\nconst float shadowDistance = 128.0; //[64.0 128.0 192.0]\r\nconst float other = 1.0;\nconst float shadowDistance = 128.0;\nz";
        String rewritten = o.applyToSource(src);
        check(rewritten.contains("const float shadowDistance = 192.0; //[64.0 128.0 192.0]\r") && rewritten.contains("const float other = 1.0;") && lines(rewritten).length == 5, "a changed constant is rewritten in place, other lines and CRLF stay: " + rewritten.replace("\n", "|"));
        check(rewritten.contains("\nconst float shadowDistance = 192.0;\n"), "every line that declares it changes");
        o.reset();
        check(o.applyToSource(src) == src, "nothing changed: the text is returned as it is");
        o.set("QUALITY", "3");
        check(o.applyToSource(src) == src, "a changed macro option does not touch constants");
        o.reset();

        // choices and switches are put into the lines that declare them
        o.set("QUALITY", "3");
        o.set("EXTRA", "false");
        o.set("NIGHT", "true");
        o.set("REFRES", "512");
        String declared = String.join("\r\n", "  #define QUALITY 2 // Quality [1 2 3]", "#define EXTRA // Extra things", "  //#define NIGHT //Night mode", "#define REFRES 256 //[128 256 512]", "#define FIXED 5 // untouched", "#ifndef EXTRA", "#define EXTRA", "#endif", "int QUALITY_2 = 2;");
        String applied = o.applyToSource(declared);
        String[] a = applied.split("\r\n", -1);
        check(a[0].equals("  #define QUALITY 3 // Quality [1 2 3]"), "a choice changes its value in the #define line and keeps the indent and comment: " + a[0]);
        check(a[1].equals("//#define EXTRA // Extra things"), "a switch turned off is commented out: " + a[1]);
        check(a[2].equals("  #define NIGHT //Night mode"), "a switch turned on loses the //: " + a[2]);
        check(a[3].equals("#define REFRES 512 //[128 256 512]") && a[4].equals("#define FIXED 5 // untouched"), "other lines are the same");
        check(a[5].equals("#ifndef EXTRA") && a[6].equals("#define EXTRA") && a[8].equals("int QUALITY_2 = 2;") && a.length == 9, "an include guard is not changed, and neither is other code");
        o.reset();
        o.set("EXTRA", "true");
        check(o.applyToSource(declared) == declared, "choosing the default changes nothing");
        o.set("QUALITY", "2");
        o.set("NIGHT", "false");
        check(o.applyToSource(declared) == declared, "...and neither does choosing the default again");
        ShaderOptions twoFiles = ShaderOptions.discover(new PackSource.Memory().put("a.glsl", "#define Z 1 //[1 2]").put("b.glsl", "#define Z 1 //[1 2]\n#define W //x\n"));
        twoFiles.set("Z", "2");
        twoFiles.set("W", "false");
        check(twoFiles.applyToSource("#define Z 1 //[1 2]\n#define W //x\n").equals("#define Z 2 //[1 2]\n//#define W //x\n"), "an option declared in two files changes in both (the same text twice is fine)");
        ShaderOptions lockedOne = ShaderOptions.discover(new PackSource.Memory().put("a.glsl", "#define Z 1 //[1 2]").put("b.glsl", "#define Z 2 //[1 2]"));
        lockedOne.set("Z", "2");
        check(lockedOne.applyToSource("#define Z 1 //[1 2]").equals("#define Z 1 //[1 2]"), "a locked option is not applied");
        o.reset();

        // the same option in two files
        ShaderOptions same = ShaderOptions.discover(new PackSource.Memory().put("a.glsl", "#define Z 1 //[1 2]").put("b.glsl", "#define Z 1 //[2 1]"));
        check(same.problems().isEmpty() && !same.get("Z").locked, "the same option twice, same meaning: fine");
        ShaderOptions diff = ShaderOptions.discover(new PackSource.Memory().put("a.glsl", "#define Z 1 //[1 2]").put("b.glsl", "#define Z 2 //[1 2]").put("c.glsl", "//#define T\n").put("d.glsl", "#define T //x"));
        check(diff.problems().size() == 2 && diff.get("Z").locked && diff.get("T").locked, "an option declared differently is reported and locked: " + diff.problems());
        check(!diff.set("Z", "2") && diff.value("Z").equals("1"), "a locked option cannot be changed");
        check(diff.load(macros("Z", "2")) == 1, "...also when loading");

        // profiles
        Map<String, List<String>> profiles = new LinkedHashMap<>();
        profiles.put("LOW", ShaderProperties.words("QUALITY:1 !EXTRA SHADOW_RES=1024 shadowDistance=64.0"));
        profiles.put("HIGH", ShaderProperties.words("profile.LOW QUALITY:3 EXTRA !world0/shadow NIGHT"));
        profiles.put("BAD", ShaderProperties.words("QUALITY:2 UNKNOWN_THING"));
        profiles.put("LOOP", ShaderProperties.words("profile.LOOP QUALITY:2 EXTRA SHADOW_RES=4096"));
        profiles.put("EMPTY", List.of());
        ShaderOptions p = mini();
        ShaderOptions.Effective eff = p.effective("HIGH", profiles);
        check(eff.values.equals(macros("QUALITY", "3", "EXTRA", "true", "SHADOW_RES", "1024", "shadowDistance", "64.0", "NIGHT", "true")), "a profile follows profile.OTHER and later tokens win: " + eff.values);
        check(eff.disabledPrograms.contains("world0/shadow") && eff.unknown.isEmpty(), "!name that is not an option disables a program");
        check(p.effective("BAD", profiles).unknown.equals(List.of("UNKNOWN_THING")) && p.effective("NOPE", profiles).unknown.equals(List.of("profile.NOPE")), "unknown tokens and profiles are listed");
        check(p.effective("LOOP", profiles).values.equals(macros("QUALITY", "2", "EXTRA", "true", "SHADOW_RES", "4096")), "a profile that includes itself does not loop");
        check(p.applyProfile("LOW", profiles) == 0 && p.value("QUALITY").equals("1") && !p.isOn("EXTRA") && p.value("SHADOW_RES").equals("1024") && p.value("shadowDistance").equals("64.0"), "applying a profile sets its values");
        check("LOW".equals(p.matchProfile(profiles)), "the profile that matches the options now");
        p.set("shadowDistance", "64");
        check("LOW".equals(p.matchProfile(profiles)), "numbers are compared as numbers (64 and 64.0)");
        p.set("QUALITY", "2");
        check(p.matchProfile(profiles) == null, "no match: custom");
        p.reset();
        check(p.matchProfile(profiles) == null, "defaults match no profile here (BAD names something unknown and never matches, EMPTY sets nothing)");
        profiles.put("BAD", ShaderProperties.words("QUALITY:2"));
        check("BAD".equals(p.matchProfile(profiles)), "a profile can match the defaults");
        check(p.applyProfile("HIGH", profiles) == 0, "applying a profile with a program token refuses nothing");
        profiles.put("OUT", ShaderProperties.words("QUALITY:9"));
        check(p.applyProfile("OUT", profiles) == 1, "a profile value that does not fit is counted");
    }

    // ---- shaders.properties ----

    private static final String PROPS = String.join("\n",
        "# a comment",
        "! another",
        "profile.LOW = QUALITY:1 !EXTRA",
        "profile.HIGH = profile.LOW QUALITY:3",
        "profile.HIGH.comment = never a profile",
        "screen = <profile> [GRAPHICS] <empty> QUALITY \\",
        "    NIGHT *",
        "screen.GRAPHICS = EXTRA SHADOW_RES [MISSING] nothing_here",
        "screen.GRAPHICS.columns = 1",
        "screen.columns = 2",
        "sliders = QUALITY REFRES",
        "#if QUALITY >= 3",
        "blend.gbuffers_water = SRC_ALPHA ONE_MINUS_SRC_ALPHA ONE ONE_MINUS_SRC_ALPHA",
        "#else",
        "blend.gbuffers_water = off",
        "#endif",
        "blend.composite.colortex4 = ONE ZERO",
        "blend.bad = ONE",
        "size.buffer.colortex1 = REFRES REFRES",
        "size.buffer.colortex2 = 1 SOMETHING",
        "alphaTest.gbuffers_textured = GREATER 0.1",
        "alphaTest.gbuffers_basic = off",
        "alphaTest.bad = GREATER",
        "alphaTest.bad2 = GREATER nope",
        "scale.composite1 = 0.5",
        "scale.composite2 = 0.5 0.25 0.75",
        "scale.bad = fast",
        "program.world0/shadow.enabled = EXTRA && QUALITY > 1",
        "program.shadow.enabled = false",
        "program.composite3.enabled = NIGHT",
        "program.composite4.enabled = QUALITY ==",
        "flip.composite.colortex2 = true",
        "flip.composite.colortex3 = FALSE",
        "flip.composite.colortex4 = maybe",
        "oldLighting = false",
        "separateAo=true",
        "shadowEntities true",
        "texture.noise = textures/REFRES.png",
        "uniform.float.a = 1",
        "variable.float.b = 2",
        "version.1.12.2 = F5",
        "#ifdef MC_OS_MAC",
        "os = other",
        "#endif",
        "#if MC_VERSION >= 11605",
        "newer = yes",
        "#endif",
        "");

    private static void properties() {
        ShaderOptions o = mini();
        ShaderProperties p = ShaderProperties.parse(PROPS, ShaderPack.loaderMacros(), o.macros());
        check(p.problems().isEmpty() || has(p.problems(), "QUALITY =="), "properties: problems only from the bad #if-free line later checked");
        check(p.profiles().keySet().equals(Set.of("LOW", "HIGH")) && p.profiles().get("HIGH").equals(List.of("profile.LOW", "QUALITY:3")), "profiles, without the .comment key");
        check(p.sliders().equals(List.of("QUALITY", "REFRES")), "sliders");
        ShaderProperties.Screen main = p.mainScreen();
        check(main != null && main.items.equals(List.of("<profile>", "[GRAPHICS]", "<empty>", "QUALITY", "NIGHT", "*")) && main.columns == 2, "the main screen: a backslash joins lines: " + (main == null ? null : main.items));
        check(p.screens().keySet().equals(Set.of("GRAPHICS")) && p.screens().get("GRAPHICS").columns == 1 && p.screens().get("GRAPHICS").items.size() == 4, "sub-screens, and .columns is not a screen");
        check(p.get("os").equals("other") && p.get("newer").equals("yes"), "the loader's macros are in effect in conditionals");
        check(p.get("oldLighting").equals("false") && !p.flag("oldLighting", true) && p.flag("separateAo", false) && p.flag("missing", true) && !p.flag("missing", false) && p.flag("version.1.12.2", true), "flags, with a default when absent or not a boolean");
        check(p.get("shadowEntities").equals("true"), "a key and a value separated by a space");
        check(p.has("blend.bad") && !p.has("nothing"), "has");
        check(p.withPrefix("flip.composite.").keySet().equals(Set.of("colortex2", "colortex3", "colortex4")), "withPrefix keeps the rest of the key");
        check(p.customUniformCount() == 2, "custom uniforms are counted");

        // options: the screens and profiles read the same however the options are set, other keys follow them
        o.set("QUALITY", "3");
        o.set("REFRES", "512");
        ShaderProperties q = ShaderProperties.parse(PROPS, ShaderPack.loaderMacros(), o.macros());
        check(q.profiles().equals(p.profiles()) && q.mainScreen().items.equals(main.items) && q.sliders().equals(p.sliders()), "profiles, screens and sliders ignore the options' macros (here QUALITY is a macro with the same name as a screen item)");
        check(q.blend("gbuffers_water", null) != null && !q.blend("gbuffers_water", null).off() && q.blend("gbuffers_water", null).factors().size() == 4, "#if QUALITY >= 3 is true after the choice");
        check(p.blend("gbuffers_water", null).off(), "...and false before it");
        check(q.bufferSize("colortex1").equals(List.of("512", "512")) && p.bufferSize("colortex1").equals(List.of("256", "256")), "an option name in a value is replaced by its value");
        check(q.bufferSize("colortex2").equals(List.of("1", "SOMETHING")) && q.bufferSize("colortex9") == null, "other words stay; absent is null");
        check(q.get("texture.noise").equals("textures/REFRES.png"), "texture paths are not changed");
        check(ShaderProperties.expand("A_B A B1 x.A 3A A-A", macros("A", "9", "B", "7")).equals("A_B 9 B1 x.A 3A 9-9"), "expansion replaces whole names only");
        check(ShaderProperties.expand("EMPTY X", macros("EMPTY", "")).equals("EMPTY X"), "a macro with no value is not substituted");

        ShaderProperties.Blend b = p.blend("composite", "colortex4");
        check(b != null && !b.off() && b.factors().equals(List.of("ONE", "ZERO")), "blend for one buffer, two factors");
        check(p.blend("bad", null) == null && has(p.problems(), "blend.bad") && p.blend("nothing", null) == null, "a blend that cannot be read is null and reported");
        ShaderProperties.AlphaTest a = p.alphaTest("gbuffers_textured");
        check(a != null && !a.off() && a.function().equals("GREATER") && a.reference() == 0.1f && p.alphaTest("gbuffers_basic").off(), "alpha test");
        check(p.alphaTest("bad") == null && p.alphaTest("bad2") == null && p.alphaTest("nothing") == null && has(p.problems(), "alphaTest.bad2"), "an alpha test that cannot be read is null and reported");
        ShaderProperties.Scale s = p.scale("composite1");
        check(s != null && s.factor() == 0.5f && s.offsetX() == 0f && p.scale("composite2").offsetY() == 0.75f && p.scale("bad") == null && p.scale("nothing") == null, "scale, with and without offsets");
        check(Boolean.TRUE.equals(p.flip("composite", "colortex2")) && Boolean.FALSE.equals(p.flip("composite", "colortex3")) && p.flip("composite", "colortex4") == null && p.flip("composite", "colortex9") == null, "flip");

        check(p.programEnabled("world0", "shadow"), "a program with an expression: EXTRA is on and QUALITY is 2");
        check(!q.programEnabled("world1", "shadow"), "the key without a dimension applies to the others (false)");
        check(!p.programEnabled("world0", "composite3"), "NIGHT is off, so the program is off");
        o.set("NIGHT", "true");
        check(ShaderProperties.parse(PROPS, ShaderPack.loaderMacros(), o.macros()).programEnabled("world0", "composite3"), "...and on after the choice");
        int before = p.problems().size();
        check(p.programEnabled("world0", "composite4") && p.problems().size() == before + 1, "an expression that cannot be read leaves the program on and is reported");
        check(p.programEnabled("world0", "nothing"), "a program the pack does not mention is on");
        ShaderProperties empty = ShaderProperties.parse(null, ShaderPack.loaderMacros(), macros());
        check(empty.all().isEmpty() && empty.mainScreen() == null && empty.profiles().isEmpty() && empty.screens().isEmpty() && empty.sliders().isEmpty(), "no file: nothing");
        check(ShaderProperties.parse("﻿a=1\r\nb = 2 \\\r\n   3\r\n", macros(), macros()).all().equals(macros("a", "1", "b", "2 3")), "BOM, CRLF and a joined line");
        check(ShaderProperties.parse("a=1\\\\\nb=2", macros(), macros()).all().equals(macros("a", "1\\\\", "b", "2")), "two backslashes at the end are not a join");
    }

    // ---- id lists ----

    private static void idMaps() {
        String text = String.join("\n",
            "block.10001 = oak_leaves minecraft:birch_leaves",
            "block.10002 = slab:type=top minecraft:stair:half=top:shape=straight mod:thing",
            "block.bad = x",
            "block.10003 = Bad_Name ok another:thing:oops",
            "block.10004 = tall:a=",
            "layer.solid = stone",
            "#ifdef FEATURE",
            "block.10005 = featured",
            "#endif",
            "item.5000 = minecraft:torch",
            "entity.100 = creeper");
        IdMaps blocks = IdMaps.read(ShaderProperties.parse(text, macros(), macros()), "block");
        check(blocks.idCount() == 4 && blocks.entryCount() == 6, "ids and names: " + blocks.idCount() + "/" + blocks.entryCount());
        IdMaps.Entry first = blocks.byId().get(10001).get(0);
        check(first.namespace().equals("minecraft") && first.name().equals("oak_leaves") && first.properties().isEmpty() && first.id().equals("minecraft:oak_leaves"), "a name with no namespace is in minecraft");
        check(blocks.byId().get(10001).size() == 2 && blocks.byId().get(10001).get(1).name().equals("birch_leaves"), "several names on one id");
        IdMaps twice = IdMaps.read(ShaderProperties.parse("block.1 = a\nblock.1 = b", macros(), macros()), "block");
        check(twice.byId().get(1).size() == 1 && twice.byId().get(1).get(0).name().equals("b"), "the same key twice: the last one counts, as in any properties file");
        IdMaps.Entry slab = blocks.byId().get(10002).get(0);
        check(slab.namespace().equals("minecraft") && slab.name().equals("slab") && slab.properties().equals(macros("type", "top")), "name:property=value");
        IdMaps.Entry stair = blocks.byId().get(10002).get(1);
        check(stair.namespace().equals("minecraft") && stair.name().equals("stair") && stair.properties().equals(macros("half", "top", "shape", "straight")), "namespace:name:p=v:p=v");
        check(blocks.byId().get(10002).get(2).id().equals("mod:thing"), "a name with another namespace");
        check(blocks.problems().size() == 3 && has(blocks.problems(), "Bad_Name") && has(blocks.problems(), "oops") && has(blocks.problems(), "tall:a="), "names that cannot be read are reported and left out: " + blocks.problems());
        check(blocks.byId().get(10003).size() == 1 && blocks.byId().get(10004).isEmpty(), "the others of that line stay");
        check(!blocks.byId().containsKey(10005), "a conditional line that is off is not read");
        check(blocks.idsOf("minecraft", "slab").equals(List.of(10002)) && blocks.idsOf("minecraft", "oak_leaves").equals(List.of(10001)) && blocks.idsOf("minecraft", "nothing").isEmpty(), "ids of a name");
        IdMaps withFeature = IdMaps.read(ShaderProperties.parse(text, macros(), macros("FEATURE", "")), "block");
        check(withFeature.byId().containsKey(10005), "...and is read when the option is on");
        check(IdMaps.read(ShaderProperties.parse(text, macros(), macros()), "item").byId().get(5000).get(0).name().equals("torch"), "item.properties");
        check(IdMaps.read(ShaderProperties.parse(text, macros(), macros()), "entity").byId().get(100).get(0).name().equals("creeper"), "entity.properties");
        check(IdMaps.read(ShaderProperties.parse(null, macros(), macros()), "block").idCount() == 0, "no file: no ids");
    }

    // ---- program lookup ----

    private static void lookup() {
        check(ProgramLookup.chain("gbuffers_water").equals(List.of("gbuffers_water", "gbuffers_terrain", "gbuffers_textured_lit", "gbuffers_textured", "gbuffers_basic")), "fallback chain of gbuffers_water: " + ProgramLookup.chain("gbuffers_water"));
        check(ProgramLookup.chain("gbuffers_hand_water").equals(List.of("gbuffers_hand_water", "gbuffers_hand", "gbuffers_textured_lit", "gbuffers_textured", "gbuffers_basic")), "fallback chain of gbuffers_hand_water");
        check(ProgramLookup.chain("composite3").equals(List.of("composite3")) && ProgramLookup.chain("final").equals(List.of("final")) && ProgramLookup.chain("gbuffers_clouds").equals(List.of("gbuffers_clouds")), "programs with no fallback");
        check(ProgramLookup.fallback("shadow_cutout").equals("shadow") && ProgramLookup.fallback("gbuffers_entities_glowing").equals("gbuffers_entities") && ProgramLookup.fallback("gbuffers_basic") == null, "single fallbacks");

        PackSource.Memory f = new PackSource.Memory()
            .put("gbuffers_basic.vsh", "v").put("gbuffers_basic.fsh", "f")
            .put("gbuffers_textured.fsh", "tf")
            .put("world0/gbuffers_terrain.vsh", "tv0").put("world0/gbuffers_terrain.fsh", "tf0")
            .put("gbuffers_terrain.vsh", "tv")
            .put("world-1/composite.fsh", "c-1").put("composite.vsh", "cv").put("world0/composite.fsh", "c0")
            .put("world0/shadowcomp.csh", "cs").put("readme.txt", "x").put("world0/sub/deeper.fsh", "d");
        ProgramLookup.Files w = ProgramLookup.find(f, "world0", "gbuffers_water");
        check(w != null && w.program.equals("gbuffers_terrain") && "world0/gbuffers_terrain.vsh".equals(w.vertex) && "world0/gbuffers_terrain.fsh".equals(w.fragment), "a program with no file uses the program it falls back to, from the dimension folder first");
        ProgramLookup.Files w1 = ProgramLookup.find(f, "world1", "gbuffers_water");
        check(w1.program.equals("gbuffers_terrain") && "gbuffers_terrain.vsh".equals(w1.vertex) && w1.fragment == null, "...and the top folder when the dimension has none; a missing stage is null, stages are not mixed with another program's: " + w1.fragment);
        ProgramLookup.Files c = ProgramLookup.find(f, "world0", "composite");
        check("world0/composite.fsh".equals(c.fragment) && "composite.vsh".equals(c.vertex) && ProgramLookup.find(f, "world-1", "composite").fragment.equals("world-1/composite.fsh"), "each stage is looked for in the dimension folder, then at the top");
        check(ProgramLookup.find(f, null, "composite").fragment == null && "composite.vsh".equals(ProgramLookup.find(f, null, "composite").vertex), "no dimension: the top folder");
        check("world0/shadowcomp.csh".equals(ProgramLookup.find(f, "world0", "shadowcomp").compute), "compute stage");
        check(ProgramLookup.find(f, "world0", "composite9") == null && ProgramLookup.find(f, "world0", "gbuffers_textured_lit").program.equals("gbuffers_textured"), "no file anywhere: null; a fallback that exists is used");
        check(ProgramLookup.programs(f, "world0").equals(Set.of("gbuffers_basic", "gbuffers_textured", "gbuffers_terrain", "composite", "shadowcomp")), "program names of a dimension: " + ProgramLookup.programs(f, "world0"));
        check(ProgramLookup.programs(f, "world-1").equals(Set.of("gbuffers_basic", "gbuffers_textured", "gbuffers_terrain", "composite")) && ProgramLookup.programs(f, null).equals(Set.of("gbuffers_basic", "gbuffers_textured", "gbuffers_terrain", "composite")), "...and without a dimension");
        check(ProgramLookup.dimensionFolders(f, null).equals(Set.of("world0", "world-1")), "dimension folders present");

        check("world0".equals(ProgramLookup.folderFor(null, "minecraft:overworld")) && "world-1".equals(ProgramLookup.folderFor(null, "minecraft:the_nether")) && "world1".equals(ProgramLookup.folderFor(null, "minecraft:the_end")) && "world1".equals(ProgramLookup.folderFor(null, "1")) && ProgramLookup.folderFor(null, "mod:deep") == null, "the three dimensions by default");
        ShaderProperties dim = ShaderProperties.parse("dimension.world-1 = -1 mod:deep\ndimension.world7=mod:seven\ndimension.world0=0 minecraft:overworld\ndimension.x.y=skip", macros(), macros());
        check("world-1".equals(ProgramLookup.folderFor(dim, "mod:deep")) && "world7".equals(ProgramLookup.folderFor(dim, "mod:seven")) && "world0".equals(ProgramLookup.folderFor(dim, "minecraft:overworld")) && "world1".equals(ProgramLookup.folderFor(dim, "minecraft:the_end")), "dimension.properties adds folders and the defaults still hold");
        check(ProgramLookup.dimensionFolders(f, dim).equals(Set.of("world0", "world-1", "world7")), "dimension folders include the ones the pack names");
    }

    // ---- what a fragment shader says ----

    private static void info() {
        String src = String.join("\n",
            "#version 130",
            "/* RENDERTARGETS: 0,3,6 */",
            "const int colortex0Format = R11F_G11F_B10F; //main",
            "const bool colortex3Clear = false;",
            "const float sunPathRotation = -40.0;",
            "#ifdef FAST",
            "/* RENDERTARGETS: 9 */",
            "const int colortex0Format = RGBA8;",
            "#endif",
            "const vec4 colortex2ClearColor = vec4(0.0, 0.0, 0.0, 0.0);",
            "void main() {}");
        ProgramInfo i = ProgramInfo.parse(src, macros());
        check(i.drawBuffers.equals(List.of(0, 3, 6)) && i.problems.isEmpty(), "RENDERTARGETS: " + i.drawBuffers);
        check(i.bufferFormat(0).equals("R11F_G11F_B10F") && i.bufferFormat(1) == null, "buffer format");
        check(!i.bufferClear(3) && i.bufferClear(0) && i.bufferClear(7), "clear is on unless the source says false");
        check(i.constants.get("sunPathRotation").equals("-40.0") && i.constants.containsKey("colortex2ClearColor") && i.constants.size() == 4, "constants in effect: " + i.constants.keySet());
        i = ProgramInfo.parse(src, macros("FAST", ""));
        check(i.drawBuffers.equals(List.of(9)) && i.bufferFormat(0).equals("RGBA8"), "the last RENDERTARGETS counts, and the last constant; an inactive branch is ignored without FAST");
        check(ProgramInfo.parse("/* DRAWBUFFERS:7 */\n/* DRAWBUFFERS:71 */", macros()).drawBuffers.equals(List.of(7, 1)), "a later DRAWBUFFERS replaces an earlier one (composite writes a second output only in a later branch)");
        check(ProgramInfo.parse("/* DRAWBUFFERS:0257 */", macros()).drawBuffers.equals(List.of(0, 2, 5, 7)), "DRAWBUFFERS digits");
        check(ProgramInfo.parse("/* DRAWBUFFERS:01 */\n/* RENDERTARGETS: 5 */", macros()).drawBuffers.equals(List.of(5)), "RENDERTARGETS wins over DRAWBUFFERS");
        check(ProgramInfo.parse("/* RENDERTARGETS: 5 */\n/* DRAWBUFFERS:01 */", macros()).drawBuffers.equals(List.of(5)), "...whichever comes last");
        check(ProgramInfo.parse("void main() {}", macros()).drawBuffers == null, "no declaration: null");
        ProgramInfo bad = ProgramInfo.parse("/* RENDERTARGETS: 1,,2 */", macros());
        check(bad.drawBuffers == null && bad.problems.size() == 1, "an unreadable list is reported");
        check(ProgramInfo.parse("/* RENDERTARGETS: 40 */\n/* DRAWBUFFERS:0 */", macros()).drawBuffers.equals(List.of(0)), "a buffer number over 31 is refused, and the other declaration is used");
        check(ProgramInfo.parse("#if 1 / 0\n#endif", macros()).problems.size() == 1, "conditional problems are passed on");
    }

    // ---- zip ----

    private static byte[] zip(Map<String, String> entries) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(bytes)) {
            for (Map.Entry<String, String> e : entries.entrySet()) {
                out.putNextEntry(new ZipEntry(e.getKey()));
                out.write(e.getValue().getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    private static boolean refuses(byte[] zip, String part) {
        try {
            ZipPack.read(zip);
            return false;
        } catch (ShaderPackException e) {
            return part == null || e.getMessage().contains(part);
        }
    }

    private static void zips() throws Exception {
        ZipPack.Result r = ZipPack.read(zip(macros("shaders/a.fsh", "A", "shaders/lib/b.glsl", "B", "pack.mcmeta", "{}", "other/x.txt", "x")));
        check(r.root.isEmpty() && r.shaders.paths().equals(Set.of("a.fsh", "lib/b.glsl")) && r.shaders.text("lib/b.glsl").equals("B") && r.shaders.read("pack.mcmeta") == null && r.skipped.isEmpty(), "shaders/ at the top of the zip; other files are not part of it");
        r = ZipPack.read(zip(macros("MyPack/shaders/a.fsh", "A", "MyPack/pack.mcmeta", "{}")));
        check(r.root.equals("MyPack/") && r.shaders.paths().equals(Set.of("a.fsh")), "a zip made from a folder: everything inside one top-level folder");
        r = ZipPack.read(zip(macros("shaders/a.fsh", "top", "Other/shaders/a.fsh", "inner")));
        check(r.root.isEmpty() && r.shaders.text("a.fsh").equals("top"), "shaders/ at the top wins over one inside a folder");
        check(refuses(zip(macros("A/shaders/a.fsh", "1", "B/shaders/a.fsh", "2")), "several folders"), "two folders that each hold shaders is refused");
        check(refuses(zip(macros("readme.txt", "x")), "no shaders folder") && refuses(zip(macros("a/b/shaders/x.fsh", "x")), "no shaders folder"), "no shaders folder");
        check(refuses(new byte[0], "empty") && refuses(null, "empty") && refuses("not a zip at all".getBytes(StandardCharsets.UTF_8), null), "empty and not a zip");
        r = ZipPack.read(zip(macros("shaders/ok.fsh", "ok", "shaders/../evil.fsh", "e", "/abs/x", "x", "shaders\\win.fsh", "w")));
        check(r.shaders.paths().equals(Set.of("ok.fsh", "win.fsh")) && r.skipped.size() == 1 && r.skipped.get(0).contains("evil.fsh"), "a path with .. is skipped and reported, backslashes become slashes, a leading slash is dropped (and the file is outside shaders/): " + r.shaders.paths() + r.skipped);
        ByteArrayOutputStream dup = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(dup)) {
            for (String body : new String[] {"first", "second"}) {
                out.putNextEntry(new ZipEntry("shaders/d.fsh"));
                out.write(body.getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
        } catch (java.util.zip.ZipException expected) {
            // the JDK refuses duplicate names on write; the reader's duplicate rule is then only reachable with hand-made zips
        }
        // Limits
        ByteArrayOutputStream bigEntry = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(bigEntry)) {
            out.putNextEntry(new ZipEntry("shaders/big.glsl"));
            byte[] chunk = new byte[1024 * 1024];
            for (int i = 0; i < ZipPack.MAX_ENTRY_BYTES / (1024 * 1024) + 1; i++) out.write(chunk);
            out.closeEntry();
        }
        check(refuses(bigEntry.toByteArray(), "larger than"), "a file over the size limit is refused");
        ByteArrayOutputStream manyEntries = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(manyEntries)) {
            for (int i = 0; i <= ZipPack.MAX_ENTRIES; i++) {
                out.putNextEntry(new ZipEntry("shaders/f" + i + ".glsl"));
                out.closeEntry();
            }
        }
        check(refuses(manyEntries.toByteArray(), "more than"), "too many files is refused");
        ByteArrayOutputStream bomb = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(bomb)) {
            byte[] chunk = new byte[ZipPack.MAX_ENTRY_BYTES - 1];
            for (int i = 0; i < ZipPack.MAX_TOTAL_BYTES / chunk.length + 2; i++) {
                out.putNextEntry(new ZipEntry("shaders/z" + i + ".glsl"));
                out.write(chunk);
                out.closeEntry();
            }
        }
        check(refuses(bomb.toByteArray(), "unpacks to more than"), "files that together unpack to too much are refused");
        boolean threw = false;
        try {
            new PackSource.Memory().put("../x", "x");
        } catch (IllegalArgumentException e) {
            threw = true;
        }
        check(threw && PackSource.clean("a/../b") == null && PackSource.clean("./a/b") != null && "a/b".equals(PackSource.clean("/a\\b")) && PackSource.clean("a//b") == null && PackSource.clean("") == null && PackSource.clean("a\0b") == null && PackSource.clean("x".repeat(300)) == null, "path cleaning");
    }

    // ---- everything together on a made-up pack ----

    private static byte[] miniPackZip() throws Exception {
        Map<String, String> files = new LinkedHashMap<>();
        files.put("shaders/shaders.properties", String.join("\n",
            "profile.LOW = QUALITY:1 !EXTRA",
            "profile.HIGH = QUALITY:3 EXTRA",
            "screen = <profile> [GRAPHICS] QUALITY info_text ghost",
            "screen.GRAPHICS = EXTRA SHADOW_RES [NOWHERE] shadowDistance",
            "sliders = QUALITY shadowDistance unknown_slider",
            "#if QUALITY >= 3",
            "program.world0/composite.enabled = false",
            "#endif",
            "size.buffer.colortex1 = REFRES REFRES"));
        files.put("shaders/lang/en_US.lang", "option.QUALITY=Quality\noption.info_text=Some words\nscreen.GRAPHICS=Graphics\n");
        files.put("shaders/lib/opts.glsl", OPTS);
        files.put("shaders/world0/composite.vsh", "#version 130\n#define VERTEX_SHADER\nvoid main() {}");
        files.put("shaders/world0/composite.fsh", String.join("\n",
            "#version 130",
            "#define FRAGMENT_SHADER",
            "#include \"/lib/opts.glsl\"",
            "#if QUALITY >= 3",
            "/* RENDERTARGETS: 0,1 */",
            "#else",
            "/* RENDERTARGETS: 0 */",
            "#endif",
            "const int colortex0Format = RGBA16F;"));
        files.put("shaders/world0/final.fsh", "#include \"/lib/missing.glsl\"\nvoid main() {}");
        files.put("shaders/block.properties", "block.1 = stone\nblock.2 = oak_leaves");
        return zip(files);
    }

    private static void facade() throws Exception {
        ShaderPack pack = ShaderPack.loadZip(miniPackZip());
        check(pack.options.has("QUALITY") && pack.lang.option("QUALITY").equals("Quality") && pack.lang.screen("GRAPHICS").equals("Graphics") && pack.lang.get("nothing") == null && pack.lang.size() == 3, "the pack reads its options and its language file");
        check(pack.options.has("shadowDistance") && pack.options.has("REFRES"), "options from the pack's source");
        List<String> audit = pack.audit();
        check(audit.size() == 3 && has(audit, "no sub-screen [NOWHERE]") && has(audit, "ghost is not an option") && has(audit, "unknown_slider"), "the audit finds a missing sub-screen, a name that is neither option nor label, and a bad slider: " + audit);
        check(pack.screenLabels().equals(Set.of("info_text", "ghost")), "names on a screen that are not options: " + pack.screenLabels());
        List<String> shown = new ArrayList<>();
        for (ShaderOptions.Option o : pack.screenOptions()) shown.add(o.name);
        check(shown.equals(List.of("QUALITY", "EXTRA", "SHADOW_RES", "shadowDistance")), "screen options: only options named by screens, sliders or profiles: " + shown);
        check(pack.properties().bufferSize("colortex1").equals(List.of("256", "256")), "properties see the options");
        pack.options.set("REFRES", "512");
        check(pack.properties().bufferSize("colortex1").equals(List.of("512", "512")), "...and follow a change");
        check(pack.blocks().idCount() == 2 && pack.items().idCount() == 0 && pack.entities().idCount() == 0, "id lists");
        check("world0".equals(pack.dimensionFolder("minecraft:overworld")) && pack.dimensionFolder("mod:x") == null, "dimension folder");
        check("HIGH".equals(pack.options.matchProfile(pack.properties().profiles())) == false && pack.options.matchProfile(pack.properties().profiles()) == null, "the defaults match none of the two profiles");
        pack.options.applyProfile("LOW", pack.properties().profiles());
        check("LOW".equals(pack.options.matchProfile(pack.properties().profiles())), "after applying LOW the pack's own profile matches");
        pack.options.reset();
        pack.options.set("REFRES", "256");

        ShaderPack.Program c = pack.program("world0", "composite");
        check(c != null && c.files.vertex.equals("world0/composite.vsh") && c.problems().isEmpty() && c.vertex.text.contains("VERTEX_SHADER") && c.compute == null, "a program: its files, expanded text and no problems: " + c.problems());
        check(c.fragment.text.contains("#define QUALITY 2") && c.fragment.text.contains("const int colortex0Format = RGBA16F;"), "the include is in the text");
        check(c.info.drawBuffers.equals(List.of(0)) && c.info.bufferFormat(0).equals("RGBA16F"), "outputs follow the options (QUALITY 2): " + c.info.drawBuffers);
        pack.options.set("QUALITY", "3");
        check(pack.program("world0", "composite").info.drawBuffers.equals(List.of(0, 1)), "...and a change of option: " + pack.program("world0", "composite").info.drawBuffers);
        check(!pack.properties().programEnabled("world0", "composite"), "the properties file can switch the program off with the same option");
        pack.options.set("shadowDistance", "192.0");
        check(pack.program("world0", "composite").fragment.text.contains("const float shadowDistance = 192.0;"), "a constant the player changed is rewritten in the program text");
        ShaderPack.Program f = pack.program("world0", "final");
        check(f != null && f.problems().size() == 1 && f.problems().get(0).contains("missing.glsl") && f.info.drawBuffers == null, "a program whose include is missing is reported");
        check(pack.program("world0", "nothing") == null && pack.program("world1", "composite") == null, "no such program: null (the composite files are only in world0)");
        check(ShaderPack.loaderMacros().containsKey("MC_VERSION") && !ShaderPack.loaderMacros().containsKey("IS_IRIS"), "the loader does not claim to be Iris");

        boolean threw = false;
        try {
            ShaderPack.load(new PackSource.Memory());
        } catch (ShaderPackException e) {
            threw = true;
        }
        check(threw, "an empty shaders folder is refused");
        ShaderPack bare = ShaderPack.load(new PackSource.Memory().put("a.fsh", "void main() {}"));
        check(bare.options.all().isEmpty() && bare.audit().isEmpty() && bare.properties().all().isEmpty() && bare.lang.size() == 0 && bare.program("world0", "a").files.fragment.equals("a.fsh"), "a pack with only a shader: no options, no settings");
    }

    // ---- a real pack, when one is given ----

    private static void realPack() throws Exception {
        String path = System.getProperty("vbv.shaderpack");
        if (path == null || path.isEmpty()) {
            System.out.println("(no -Dvbv.shaderpack: real-pack checks skipped)");
            return;
        }
        byte[] zip = Files.readAllBytes(Paths.get(path));
        ShaderPack pack = ShaderPack.loadZip(zip);
        System.out.println("real pack: " + pack.files.paths().size() + " files, " + pack.options.all().size() + " options");
        check(!pack.options.all().isEmpty(), "real pack: options found");
        check(pack.options.problems().isEmpty(), "real pack: options declared consistently: " + pack.options.problems());
        ShaderProperties props = pack.properties();
        check(props.problems().isEmpty(), "real pack: shaders.properties reads without problems: " + props.problems());
        check(!props.profiles().isEmpty() && props.mainScreen() != null, "real pack: has profiles and a main screen");
        check(pack.audit().isEmpty(), "real pack: screens, profiles and sliders fit its options: " + pack.audit());
        check(pack.blocks().problems().isEmpty() && pack.items().problems().isEmpty() && pack.entities().problems().isEmpty(), "real pack: id lists read without problems");
        int programs = 0;
        for (String dim : ProgramLookup.dimensionFolders(pack.files, pack.dimensions())) {
            for (String name : ProgramLookup.programs(pack.files, dim)) {
                ShaderPack.Program program = pack.program(dim, name);
                check(program != null, "real pack: " + dim + "/" + name + " can be read");
                if (program == null) continue;
                programs++;
                check(program.problems().isEmpty(), "real pack: " + dim + "/" + name + " has no include or condition problems: " + program.problems());
            }
        }
        check(programs > 0, "real pack: programs read");
        // Each switch and choice, one at a time: the properties file must keep reading without problems.
        int tried = 0;
        for (ShaderOptions.Option o : new ArrayList<>(pack.options.all().values())) {
            if (o.locked) continue;
            for (String v : o.values) {
                if (v.equals(o.defaultValue)) continue;
                pack.options.set(o.name, v);
                tried++;
                List<String> problems = pack.properties().problems();
                check(problems.isEmpty(), "real pack: properties read with " + o.name + " = " + v + ": " + problems);
                if (!problems.isEmpty()) break;
                if (o.kind != ShaderOptions.Kind.CONST || !o.values.isEmpty()) {
                    // The choice has to end up in the line that declares the option: declare it again from the changed text.
                    String changed = pack.options.applyToSource(pack.files.text(o.file));
                    ShaderOptions again = ShaderOptions.discover(new PackSource.Memory().put(o.file, changed));
                    check(again.has(o.name) && again.get(o.name).defaultValue.equals(v), "real pack: " + o.name + " = " + v + " is written into " + o.file + " (reads back as " + (again.has(o.name) ? again.get(o.name).defaultValue : "nothing") + ")");
                }
            }
            pack.options.reset();
        }
        System.out.println("real pack: " + programs + " programs read, " + tried + " option changes tried");
        check(tried > 0, "real pack: option changes tried");
    }
}
