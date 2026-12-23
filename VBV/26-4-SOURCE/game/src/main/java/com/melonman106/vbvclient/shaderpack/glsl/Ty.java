package com.melonman106.vbvclient.shaderpack.glsl;

import java.util.HashMap;
import java.util.Map;

/**
 * A shader type: a scalar, vector, matrix, sampler, struct, array, void, or unknown. Types are compared by {@link #name}.
 * Unknown ("?") is what the front end uses when it cannot tell, and it never causes a change.
 */
public final class Ty {
    public static final Ty UNKNOWN = new Ty("?", null, -1);
    public static final Ty VOID = new Ty("void", null, -1);
    public static final Ty BOOL = new Ty("bool", null, -1);
    public static final Ty INT = new Ty("int", null, -1);
    public static final Ty UINT = new Ty("uint", null, -1);
    public static final Ty FLOAT = new Ty("float", null, -1);

    private static final Map<String, Ty> CACHE = new HashMap<>();

    public final String name;
    /** For an array: the element type; else null. */
    public final Ty elem;
    /** For an array: the length, or -1 when not known. */
    public final int len;

    private Ty(String name, Ty elem, int len) {
        this.name = name;
        this.elem = elem;
        this.len = len;
    }

    /** The type with this name (not for arrays and structs of the shader: those are made by {@link #struct} and {@link #array}). */
    public static synchronized Ty of(String name) {
        Ty t = CACHE.get(name);
        if (t == null) {
            t = new Ty(name, null, -1);
            CACHE.put(name, t);
        }
        return t;
    }

    public static Ty array(Ty elem, int len) {
        return new Ty(elem.name + "[" + (len < 0 ? "" : Integer.toString(len)) + "]", elem, len);
    }

    public static Ty vec(char base, int n) {
        if (n == 1) return scalar(base);
        String prefix = base == 'f' ? "vec" : base == 'i' ? "ivec" : base == 'u' ? "uvec" : "bvec";
        return of(prefix + n);
    }

    public static Ty scalar(char base) {
        return base == 'f' ? FLOAT : base == 'i' ? INT : base == 'u' ? UINT : BOOL;
    }

    public static Ty mat(int cols, int rows) {
        return of(cols == rows ? "mat" + cols : "mat" + cols + "x" + rows);
    }

    public boolean unknown() {
        return this == UNKNOWN || name.equals("?");
    }

    public boolean isArray() {
        return elem != null;
    }

    /** 'f', 'i', 'u', 'b' for a scalar, vector or matrix; 0 for the rest. */
    public char base() {
        if (elem != null) return 0;
        switch (name) {
            case "float": case "vec2": case "vec3": case "vec4": return 'f';
            case "int": case "ivec2": case "ivec3": case "ivec4": return 'i';
            case "uint": case "uvec2": case "uvec3": case "uvec4": return 'u';
            case "bool": case "bvec2": case "bvec3": case "bvec4": return 'b';
            default: return isMatrix() ? 'f' : 0;
        }
    }

    public boolean isMatrix() {
        return elem == null && name.startsWith("mat") && name.length() >= 4 && Character.isDigit(name.charAt(3));
    }

    public boolean isScalar() {
        return this == FLOAT || this == INT || this == UINT || this == BOOL || name.equals("float") || name.equals("int")
            || name.equals("uint") || name.equals("bool");
    }

    public boolean isVector() {
        return base() != 0 && !isScalar() && !isMatrix();
    }

    /** Number of components of a scalar (1) or vector; columns of a matrix. */
    public int cols() {
        if (isScalar()) return 1;
        if (isMatrix()) return name.charAt(3) - '0';
        if (isVector()) return name.charAt(name.length() - 1) - '0';
        return 0;
    }

    /** Rows of a matrix; for a scalar or vector the same as {@link #cols()}. */
    public int rows() {
        if (isMatrix()) return name.length() == 4 ? cols() : name.charAt(5) - '0';
        return cols();
    }

    public boolean isNumeric() {
        char b = base();
        return b == 'f' || b == 'i' || b == 'u';
    }

    public boolean isSampler() {
        return elem == null && name.contains("sampler");
    }

    /** Same shape, other base type: int to float gives vec for ivec, float for int. Matrices keep their shape. */
    public Ty withBase(char base) {
        if (isMatrix() || isScalar()) return isMatrix() ? this : scalar(base);
        return vec(base, cols());
    }

    @Override
    public String toString() {
        return name;
    }

    /** The name of the built-in type {@code n} is, or null. */
    public static Ty builtin(String n) {
        switch (n) {
            case "void": return VOID;
            case "bool": return BOOL;
            case "int": return INT;
            case "uint": return UINT;
            case "float": return FLOAT;
            default: break;
        }
        if ((n.startsWith("vec") || n.startsWith("ivec") || n.startsWith("uvec") || n.startsWith("bvec"))) {
            char last = n.charAt(n.length() - 1);
            if (n.length() <= 5 && last >= '2' && last <= '4' && (n.equals("vec" + last) || n.equals("ivec" + last)
                || n.equals("uvec" + last) || n.equals("bvec" + last))) return of(n);
            return null;
        }
        if (n.startsWith("mat")) {
            if (n.length() == 4 && n.charAt(3) >= '2' && n.charAt(3) <= '4') return of(n);
            if (n.length() == 6 && n.charAt(4) == 'x' && n.charAt(3) >= '2' && n.charAt(3) <= '4' && n.charAt(5) >= '2'
                && n.charAt(5) <= '4') return of(n);
            return null;
        }
        if (n.startsWith("sampler") || n.startsWith("isampler") || n.startsWith("usampler")) {
            switch (n) {
                case "sampler2D": case "sampler3D": case "samplerCube": case "sampler2DShadow": case "samplerCubeShadow":
                case "sampler2DArray": case "sampler2DArrayShadow": case "isampler2D": case "isampler3D": case "isamplerCube":
                case "isampler2DArray": case "usampler2D": case "usampler3D": case "usamplerCube": case "usampler2DArray":
                    return of(n);
                default:
                    return null;
            }
        }
        return null;
    }
}
