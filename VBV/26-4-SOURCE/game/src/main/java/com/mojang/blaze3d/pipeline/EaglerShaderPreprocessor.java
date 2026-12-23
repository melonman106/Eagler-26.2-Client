package com.mojang.blaze3d.pipeline;

import com.mojang.renderpearl.api.device.DeviceInfo;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.client.renderer.ShaderDefines;
import net.minecraft.resources.Identifier;

/**
 * Browser shader preprocessor for the Eaglercraft 26.4 GLSL dialect: resolves
 * #include <namespace:path> via ShaderSource, injects ShaderDefines and capability
 * macros, and expands the EAGLER_* macros used by the EPK shaders.
 */
public final class EaglerShaderPreprocessor {
   private EaglerShaderPreprocessor() {
   }

   public record Result(String source, Map<String, Integer> vertexInputs, Map<String, Integer> inputAttachments) {
   }

   private static final Pattern INCLUDE_PATTERN = Pattern.compile(
      "^(?:[ \\t]*)#[ \\t]*(?:include|moj_import)[ \\t]*[<\\\"]([^>\\\"]+)[>\\\"][ \\t]*(?://[^\\n]*)?\\r?\\n?", Pattern.MULTILINE
   );
   private static final Pattern VERSION_PATTERN = Pattern.compile("^[ \\t]*#version[^\\r\\n]*(?:\\r?\\n)?", Pattern.MULTILINE);
   private static final Pattern EXPLICIT_VERTEX_INPUT = Pattern.compile(
      "layout\\s*\\(\\s*location\\s*=\\s*(\\d+)\\s*\\)\\s*in\\s+(?:[A-Za-z_][A-Za-z0-9_]*\\s+)*?([A-Za-z_][A-Za-z0-9_]*)\\s*;"
   );

   public static Result process(
      final String shaderName, final String source, final ShaderSource shaderSource,
      final ShaderDefines defines, final DeviceInfo deviceInfo, final ShaderType type
   ) {
      Map<String, Integer> vertexInputs = new LinkedHashMap<>();
      Map<String, Integer> inputAttachments = new LinkedHashMap<>();
      StringBuilder header = new StringBuilder();
      if (defines != null && !defines.isEmpty()) {
         header.append(defines.asSourceDirectives());
      }
      if (deviceInfo != null) {
         if (deviceInfo.isZZeroToOne()) {
            header.append("#define RENDERPEARL_DEPTH_IS_ZERO_TO_ONE 1\n");
         }
         if (deviceInfo.hintsAndWorkarounds().isExplicitDepthRequired()) {
            header.append("#define RENDERPEARL_EXPLICIT_DEPTH_INVARIANCE 1\n");
         }
         if (deviceInfo.features().shaderDrawParameters()) {
            header.append("#define RENDERPEARL_INSTANCE_INDEX_INCLUDES_BASE_INSTANCE 1\n");
         }
      }
      String expanded = expandIncludes(source, shaderSource, new ArrayDeque<>());
      String versionLine = null;
      Matcher vm = VERSION_PATTERN.matcher(expanded);
      if (vm.find()) {
         versionLine = vm.group();
         expanded = expanded.substring(0, vm.start()) + expanded.substring(vm.end());
      }
      boolean[] state = new boolean[1];
      String body = expandMacros(expanded, type, vertexInputs, inputAttachments, state);
      if (type == ShaderType.VERTEX) {
         Matcher im = EXPLICIT_VERTEX_INPUT.matcher(body);
         while (im.find()) {
            vertexInputs.putIfAbsent(im.group(2), Integer.parseInt(im.group(1)));
         }
      }
      StringBuilder out = new StringBuilder(body.length() + header.length() + 512);
      if (versionLine != null) {
         out.append(versionLine);
         if (!versionLine.endsWith("\n")) {
            out.append('\n');
         }
      }
      out.append(header);
      if (state[0]) {
         out.append("highp ivec4 eaglerTexelFetchBuffer(highp isampler2D tex, int index) {\n")
            .append("    int w = textureSize(tex, 0).x;\n")
            .append("    return texelFetch(tex, ivec2(index % w, index / w), 0);\n")
            .append("}\n");
      }
      out.append(body);
      return new Result(out.toString(), vertexInputs, inputAttachments);
   }

   private static String expandIncludes(final String source, final ShaderSource shaderSource, final Deque<String> stack) {
      if (source == null) {
         return "";
      }
      Matcher matcher = INCLUDE_PATTERN.matcher(source);
      StringBuffer out = new StringBuffer(source.length());
      while (matcher.find()) {
         String path = matcher.group(1).trim();
         String replacement;
         if (stack.contains(path) || shaderSource == null) {
            replacement = "// [eagler] skipped recursive/missing include " + path + "\n";
         } else {
            Identifier id = Identifier.tryParse(path);
            ShaderSource.CachedIncludeSource include = id == null ? null : shaderSource.getInclude(id);
            if (include == null || include.content() == null) {
               replacement = "// [eagler] missing include " + path + "\n";
            } else {
               stack.push(path);
               replacement = expandIncludes(include.content(), shaderSource, stack);
               stack.pop();
               if (!replacement.endsWith("\n")) {
                  replacement = replacement + "\n";
               }
            }
         }
         matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
      }
      matcher.appendTail(out);
      return out.toString();
   }

   private static boolean isIdentPart(final char c) {
      return Character.isLetterOrDigit(c) || c == '_';
   }

   private static String expandMacros(
      final String source, final ShaderType type, final Map<String, Integer> vertexInputs,
      final Map<String, Integer> inputAttachments, final boolean[] state
   ) {
      StringBuilder out = new StringBuilder(source.length() + 256);
      int i = 0;
      int len = source.length();
      while (i < len) {
         char c = source.charAt(i);
         if (c == 'E' && source.startsWith("EAGLER_", i) && (i == 0 || !isIdentPart(source.charAt(i - 1)))) {
            int nameEnd = i + 7;
            while (nameEnd < len && isIdentPart(source.charAt(nameEnd))) {
               nameEnd++;
            }
            String name = source.substring(i, nameEnd);
            if ("EAGLER_VERT_POSITION".equals(name)) {
               out.append("gl_Position");
               i = nameEnd;
               continue;
            }
            if ("EAGLER_FRAG_COLOR".equals(name)) {
               out.append("eaglerFragColor");
               i = nameEnd;
               continue;
            }
            if ("EAGLER_FRAG_DEPTH".equals(name)) {
               out.append("gl_FragDepth");
               i = nameEnd;
               continue;
            }
            int j = nameEnd;
            while (j < len && (source.charAt(j) == ' ' || source.charAt(j) == '\t')) {
               j++;
            }
            if (j < len && source.charAt(j) == '(' && isFunctionalMacro(name)) {
               int depth = 0;
               int k = j;
               boolean inString = false;
               char quote = 0;
               while (k < len) {
                  char ch = source.charAt(k);
                  if (inString) {
                     if (ch == '\\') {
                        k += 2;
                        continue;
                     }
                     if (ch == quote) {
                        inString = false;
                     }
                  } else if (ch == '"' || ch == '\'') {
                     inString = true;
                     quote = ch;
                  } else if (ch == '(') {
                     depth++;
                  } else if (ch == ')') {
                     depth--;
                     if (depth == 0) {
                        break;
                     }
                  }
                  k++;
               }
               if (k < len && depth == 0) {
                  String[] args = splitArgs(source.substring(j + 1, k));
                  String replacement = macroReplacement(name, args, vertexInputs, inputAttachments, state);
                  if (replacement != null) {
                     out.append(replacement);
                     i = k + 1;
                     continue;
                  }
               }
            }
         }
         out.append(c);
         i++;
      }
      return out.toString();
   }

   private static boolean isFunctionalMacro(final String name) {
      return switch (name) {
         case "EAGLER_IN", "EAGLER_OUT", "EAGLER_FRAG_OUT", "EAGLER_TEXTURE_2D", "EAGLER_TEXTURE_2D_LOD",
            "EAGLER_TEXEL_FETCH_BUFFER", "EAGLER_INPUT_ATTACHMENT" -> true;
         default -> false;
      };
   }

   private static String[] splitArgs(final String text) {
      if (text.trim().isEmpty()) {
         return new String[0];
      }
      List<String> args = new ArrayList<>();
      int depthParen = 0;
      int depthBracket = 0;
      int start = 0;
      for (int i = 0; i < text.length(); i++) {
         char c = text.charAt(i);
         if (c == '(') {
            depthParen++;
         } else if (c == ')') {
            depthParen--;
         } else if (c == '[') {
            depthBracket++;
         } else if (c == ']') {
            depthBracket--;
         } else if (c == ',' && depthParen == 0 && depthBracket == 0) {
            args.add(text.substring(start, i).trim());
            start = i + 1;
         }
      }
      args.add(text.substring(start).trim());
      return args.toArray(new String[0]);
   }

   private static String macroReplacement(
      final String name, final String[] args, final Map<String, Integer> vertexInputs,
      final Map<String, Integer> inputAttachments, final boolean[] state
   ) {
      switch (name) {
         case "EAGLER_FRAG_OUT":
            return "layout(location = 0) out vec4 eaglerFragColor;";
         case "EAGLER_IN":
            if (args.length == 3) {
               int loc;
               try {
                  loc = Integer.parseInt(args[0].trim());
               } catch (NumberFormatException ex) {
                  loc = 0;
               }
               String varName = args[2].trim();
               vertexInputs.put(varName, loc);
               return "layout(location = " + loc + ") in " + args[1].trim() + " " + varName + ";";
            }
            if (args.length == 2) {
               return "in " + args[0].trim() + " " + args[1].trim() + ";";
            }
            return null;
         case "EAGLER_OUT":
            return args.length == 2 ? "out " + args[0].trim() + " " + args[1].trim() + ";" : null;
         case "EAGLER_TEXTURE_2D":
            return args.length == 2 ? "texture(" + args[0] + ", " + args[1] + ")" : null;
         case "EAGLER_TEXTURE_2D_LOD":
            return args.length == 3 ? "textureLod(" + args[0] + ", " + args[1] + ", " + args[2] + ")" : null;
         case "EAGLER_TEXEL_FETCH_BUFFER":
            if (args.length == 2) {
               state[0] = true;
               return "eaglerTexelFetchBuffer(" + args[0] + ", " + args[1] + ")";
            }
            return null;
         case "EAGLER_INPUT_ATTACHMENT":
            if (args.length == 2) {
               int idx;
               try {
                  idx = Integer.parseInt(args[0].trim());
               } catch (NumberFormatException ex) {
                  idx = 0;
               }
               String varName = args[1].trim();
               inputAttachments.put(varName, idx);
               return "uniform highp sampler2D " + varName;
            }
            return null;
         default:
            return null;
      }
   }
}
