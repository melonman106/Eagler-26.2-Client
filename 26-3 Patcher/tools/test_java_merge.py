#!/usr/bin/env python3
"""Checks for the Java-aware merge used by the 26.2 -> 26.3 replay."""

from __future__ import annotations

import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import java_merge


BASE = """package example;

import java.util.List;
import java.util.Map;

public class Sample {
   private int count;

   /**
    * Helper.
    */
   public int add(int left, int right) {
      return left + right;
   }

   public void tick() {
      this.count++;
   }

   public void keep() {
      System.out.println("keep");
   }

   public void removed() {
      System.out.println("removed");
   }
}
"""

# 26.3: add() was renamed in body terms, tick() gained a null guard, keep() is
# untouched, removed() was deleted and a new method appeared.
TARGET = """package example;

import java.util.List;
import java.util.Optional;

public class Sample {
   private int count;

   /**
    * Helper.
    */
   public int add(int left, int right) {
      int total = left + right;
      return total;
   }

   public void tick() {
      if (this.count < 0) {
         this.count = 0;
      }

      this.count++;
   }

   public void keep() {
      System.out.println("keep");
   }

   public void fresh() {
      System.out.println("fresh");
   }
}
"""

# Eaglercraft 26.2: add() got a platform call, tick() got a hook, keep() changed,
# removed() kept, plus a new hook method.
PATCHED = """package example;

import java.util.List;
import java.util.Map;
import net.example.Platform;

public class Sample {
   private int count;

   /**
    * Helper.
    */
   public int add(int left, int right) {
      Platform.count("add");
      return left + right;
   }

   public void tick() {
      Platform.tick();
      this.count++;
   }

   public void keep() {
      Platform.keep();
   }

   public void removed() {
      System.out.println("removed");
   }

   public void eaglerHook() {
      Platform.hook();
   }
}
"""


class TokenTests(unittest.TestCase):
    def test_balance_accepts_valid_source(self):
        ok, reason = java_merge.check_balance(BASE)
        self.assertTrue(ok, reason)

    def test_balance_rejects_unclosed_body(self):
        stripped = BASE.rstrip()
        ok, reason = java_merge.check_balance(stripped[:stripped.rfind("}")])
        self.assertFalse(ok)
        self.assertIn("unclosed", reason)

    def test_balance_ignores_literals_and_comments(self):
        source = 'class A { String s = "}}}"; // }}}\n /* {{{ */ int x; }'
        ok, reason = java_merge.check_balance(source)
        self.assertTrue(ok, reason)

    def test_balance_reports_stray_close(self):
        ok, reason = java_merge.check_balance("class A { } }")
        self.assertFalse(ok)
        self.assertIn("unexpected", reason)


class SplitTests(unittest.TestCase):
    def test_field_with_initialiser_is_keyed_by_its_name(self):
        source = """package p;

class A {
   private static final Map<String, Integer> TABLE = Maps.newHashMap();

   private int plain;
}
"""
        _, types, _ = java_merge.split_types(source)
        self.assertEqual([member.key for member in types[0].members],
                         ["field TABLE", "field plain"])

    def test_nested_record_is_keyed_by_name_not_components(self):
        source = """package p;

class A {
   public record Configs(ShaderSource shader, int count) {
   }

   private static class Helper {
      private int value;
   }
}
"""
        _, types, _ = java_merge.split_types(source)
        keys = [member.key for member in types[0].members]
        self.assertEqual(keys, ["type Configs", "type Helper"])

    def test_members_on_one_line_are_split(self):
        source = "package p;\n\nclass A {\n   int x;   int y;\n}\n"
        _, types, _ = java_merge.split_types(source)
        self.assertEqual([member.key for member in types[0].members], ["field x", "field y"])
        self.assertIn("int y", types[0].members[1].text)

    def test_annotation_type_keeps_its_declaration_and_imports_first(self):
        source = (
            "package p;\n\n"
            "import java.lang.annotation.Retention;\n"
            "import java.lang.annotation.RetentionPolicy;\n\n"
            "@Retention(RetentionPolicy.RUNTIME)\n"
            "public @interface Marked {\n"
            '   String value() default "";\n'
            "}\n"
        )
        text, info = java_merge.reconcile(source, source, source)
        self.assertTrue(java_merge.check_balance(text)[0], java_merge.check_balance(text)[1])
        self.assertTrue(text.startswith("package p;\n\nimport "), text)
        self.assertLess(text.index("import java.lang.annotation.Retention;"), text.index("@Retention"))
        self.assertEqual(text.count("@interface Marked"), 1, text)
        self.assertIn("public @interface Marked", text)
        self.assertIn('String value() default "";', text)

    def test_split_finds_header_and_type(self):
        header, types, _ = java_merge.split_types(BASE)
        self.assertIn("package example;", header)
        self.assertEqual([part.key for part in types], ["type Sample"])

    def test_members_keep_javadoc_and_order(self):
        _, types, _ = java_merge.split_types(BASE)
        keys = [member.key for member in types[0].members]
        self.assertEqual(keys[0], "field count")
        self.assertIn("add(intleft,intright)", keys)
        self.assertEqual(len(keys), 5)
        add = next(member for member in types[0].members if member.key.startswith("add("))
        self.assertIn("/**", add.text)
        self.assertIn("Helper.", add.text)

    def test_comments_between_types_survive(self):
        source = (
            "package p;\n\n"
            "class A {\n}\n\n"
            "// between the types\n"
            "class B {\n}\n\n"
            "/* trailing note */\n"
        )
        text, info = java_merge.reconcile(source, source, source)
        self.assertEqual(text, source)

    def test_self_merge_is_byte_identical(self):
        text, info = java_merge.reconcile(BASE, BASE, BASE)
        self.assertEqual(text, BASE)

    def test_render_round_trips_unchanged_source(self):
        header, types, _ = java_merge.split_types(BASE)
        rebuilt = header + "\n\n" + "\n\n".join(java_merge._render_type(part) for part in types) + "\n"
        self.assertEqual(java_merge.tokenize(rebuilt) and java_merge.normalized(java_merge.tokenize(rebuilt)),
                         java_merge.normalized(java_merge.tokenize(BASE)))


class ReconcileTests(unittest.TestCase):
    def setUp(self):
        self.text, self.info = java_merge.reconcile(TARGET, BASE, PATCHED)
        self.assertTrue(java_merge.check_balance(self.text)[0], java_merge.check_balance(self.text)[1])

    def test_patched_only_change_is_kept(self):
        # keep() only changed on the Eaglercraft side.
        self.assertIn('Platform.keep();', self.text)
        self.assertIn("public void keep()", self.text)

    def test_target_only_change_is_kept(self):
        # tick() changed on both sides: 26.3 wins and the hook is reported.
        self.assertIn("if (this.count < 0)", self.text)
        self.assertNotIn("Platform.tick();", self.text)
        self.assertIn("type Sample tick()", self.info.conceded)

    def test_member_added_by_patched_is_added(self):
        self.assertIn("eaglerHook", self.text)
        self.assertIn("Platform.hook();", self.text)

    def test_member_deleted_by_patched_is_dropped(self):
        self.assertNotIn("void removed()", self.text)
        self.assertIn("type Sample removed()", self.info.dropped)

    def test_member_deleted_by_patched_is_kept_when_26_3_still_has_it(self):
        base = "package p;\n\nclass A {\n   void gone() {\n   }\n}\n"
        target = "package p;\n\nclass A {\n   void gone() {\n   }\n   void fresh() {\n   }\n}\n"
        patched = "package p;\n\nclass A {\n   void fresh() {\n   }\n}\n"
        text, info = java_merge.reconcile(target, base, patched)
        self.assertIn("void gone()", text)
        self.assertIn("type A gone()", info.dropped)

    def test_import_rebinding_is_recorded(self):
        base = "package p;\n\nclass A {\n}\n"
        target = ("package p;\n\nimport old.pkg.Thing;\n\nclass A {\n"
                  "   Thing make() {\n      return null;\n   }\n}\n")
        patched = ("package p;\n\nimport new.pkg.Thing;\n\nclass A {\n"
                   "   Thing make() {\n      return null;\n   }\n}\n")
        text, info = java_merge.reconcile(target, base, patched)
        self.assertIn("import old.pkg.Thing;", text)
        self.assertNotIn("import new.pkg.Thing;", text)
        self.assertEqual(info.imports_replaced, ["Thing: new.pkg.Thing -> old.pkg.Thing"])

    def test_checked_merge_rejects_unbalanced_output(self):
        text, info, reason = java_merge.reconcile_checked("package p;\n\nclass A {\n", "class A {}\n", "class A {}\n")
        self.assertIsNone(text)
        self.assertTrue(reason)

    def test_checked_merge_returns_a_balanced_result(self):
        text, info, reason = java_merge.reconcile_checked(TARGET, BASE, PATCHED)
        self.assertIsNotNone(text, reason)
        self.assertTrue(java_merge.check_balance(text)[0])

    def test_member_added_by_target_is_kept(self):
        self.assertIn("void fresh()", self.text)

    def test_import_of_new_hook_is_merged(self):
        self.assertIn("import net.example.Platform;", self.text)
        self.assertIn("import java.util.Optional;", self.text)

    def test_concession_list_names_only_both_sided_members(self):
        self.assertEqual(self.info.conceded, ["type Sample add(intleft,intright)",
                                              "type Sample tick()"])

    def test_nested_type_added_on_both_sides_is_not_duplicated(self):
        base = "package p;\n\nclass A {\n   void tick() {\n   }\n}\n"
        target = ("package p;\n\nclass A {\n   void tick() {\n   }\n\n"
                  "   record Configs(int count) {\n   }\n}\n")
        patched = ("package p;\n\nclass A {\n   void tick() {\n   }\n\n"
                   "   record Configs(int count, int extra) {\n   }\n}\n")
        text, info = java_merge.reconcile(target, base, patched)
        self.assertEqual(text.count("record Configs"), 1, text)
        self.assertIn("type A type Configs", info.conceded)
        self.assertEqual(info.added, [])

    def test_damage_inside_one_side_is_kept_and_rejected(self):
        # The merge moves text, it does not invent fixes: a member that is broken
        # on one side stays broken, and the checked wrapper refuses it so the
        # caller can fall back to the 26.3 source.
        broken = TARGET.replace("   public void keep() {", "   public void keep() {\n      }")
        text, info = java_merge.reconcile(broken, BASE, PATCHED)
        self.assertFalse(java_merge.check_balance(text)[0])
        checked, info, reason = java_merge.reconcile_checked(broken, BASE, PATCHED)
        self.assertIsNone(checked)
        self.assertTrue(reason)


if __name__ == "__main__":
    unittest.main(verbosity=2)
