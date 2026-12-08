#!/usr/bin/env python3
"""Java-aware three-way merge for replaying the 26.2 patch set onto 26.3.

`git merge-file` merges lines. That is the wrong granularity for Java: when the
patched 26.2 side and the 26.3 side both touch different lines of the same
method, the line merge splices both edits into one body and produces a file that
does not parse. The 26.2 -> 26.3 replay hit exactly that: six files carried
orphaned `else`/`case`/`try` fragments and duplicated statements.

This module merges at Java member granularity instead:

    header (package + imports)  merged per import
    each top-level type body    split into members (fields, methods, nested
                               types, initialisers) and merged per member

For a member only one side changed, that side's text is used. For a member both
sides changed, the 26.3 text wins and the member is reported as conceded, so the
port keeps a list of members that still need hand-porting instead of emitting a
file that cannot be compiled. Members only the patched side has are kept (new
Eaglercraft hooks); members only 26.3 has are kept (new API).

Nothing here embeds Minecraft source: it only moves around text it is given.
"""

from __future__ import annotations

from dataclasses import dataclass, field
from typing import Iterable

IDENT_START = set("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ_$")
IDENT_PART = IDENT_START | set("0123456789")
TYPE_KEYWORDS = ("class", "interface", "enum", "record")
MODIFIERS = ("public", "protected", "private", "abstract", "final", "static",
             "sealed", "non-sealed", "strictfp", "default")


@dataclass(frozen=True)
class Token:
    kind: str  # ident | number | string | char | symbol
    text: str
    start: int
    end: int


def tokenize(source: str) -> list[Token]:
    """Tokenise enough Java to find braces and member boundaries.

    Comments and whitespace are dropped; literals are single tokens so their
    contents can never be mistaken for braces or keywords.
    """
    tokens: list[Token] = []
    index = 0
    length = len(source)
    while index < length:
        char = source[index]
        if char in " \t\r\n\f":
            index += 1
            continue
        if char == "/" and index + 1 < length:
            if source[index + 1] == "/":
                newline = source.find("\n", index)
                index = length if newline < 0 else newline + 1
                continue
            if source[index + 1] == "*":
                close = source.find("*/", index + 2)
                index = length if close < 0 else close + 2
                continue
        if char == '"' and source.startswith('"""', index):
            close = source.find('"""', index + 3)
            end = length if close < 0 else close + 3
            tokens.append(Token("string", source[index:end], index, end))
            index = end
            continue
        if char in "\"'":
            quote = char
            end = index + 1
            while end < length:
                if source[end] == "\\":
                    end += 2
                    continue
                if source[end] == quote:
                    end += 1
                    break
                end += 1
            tokens.append(Token("string" if quote == '"' else "char", source[index:end], index, end))
            index = end
            continue
        if char in IDENT_START:
            end = index + 1
            while end < length and source[end] in IDENT_PART:
                end += 1
            tokens.append(Token("ident", source[index:end], index, end))
            index = end
            continue
        if char.isdigit():
            end = index + 1
            while end < length and (source[end] in IDENT_PART or source[end] == "."):
                end += 1
            tokens.append(Token("number", source[index:end], index, end))
            index = end
            continue
        tokens.append(Token("symbol", char, index, index + 1))
        index += 1
    return tokens


def normalized(tokens: Iterable[Token]) -> str:
    return " ".join(token.text for token in tokens)


def check_balance(source: str) -> tuple[bool, str]:
    """True when every bracket closes in order; otherwise say what is wrong."""
    stack: list[str] = []
    pairs = {")": "(", "]": "[", "}": "{"}
    for token in tokenize(source):
        if token.kind != "symbol":
            continue
        if token.text in "([{":
            stack.append(token.text)
        elif token.text in pairs:
            if not stack or stack[-1] != pairs[token.text]:
                return False, f"unexpected '{token.text}' at offset {token.start}"
            stack.pop()
    if stack:
        return False, f"unclosed '{stack[-1]}'"
    return True, ""


@dataclass
class Member:
    key: str
    tokens: list[Token]
    text: str

    @property
    def norm(self) -> str:
        return normalized(self.tokens)


@dataclass
class TypePart:
    key: str
    header: str      # from the declaration start through the opening brace
    members: list[Member]
    closer: str      # the text after the last member through the closing brace
    prefix: str = ""  # comments and blank lines before the declaration


@dataclass
class MergeInfo:
    conceded: list[str] = field(default_factory=list)
    dropped: list[str] = field(default_factory=list)
    added: list[str] = field(default_factory=list)
    imports_replaced: list[str] = field(default_factory=list)
    patched_members: int = 0


def _line_start(source: str, offset: int) -> int:
    newline = source.rfind("\n", 0, offset)
    return 0 if newline < 0 else newline + 1


def _slice_end(source: str, offset: int) -> int:
    """End of a member slice: trailing blanks plus the newline, never the next token."""
    index = offset
    while index < len(source) and source[index] in " \t":
        index += 1
    if index < len(source) and source[index] == "\r":
        index += 1
    if index < len(source) and source[index] == "\n":
        index += 1
    return index


def _matching_brace(tokens: list[Token], open_index: int) -> int:
    depth = 0
    for index in range(open_index, len(tokens)):
        text = tokens[index].text
        if text == "{":
            depth += 1
        elif text == "}":
            depth -= 1
            if depth == 0:
                return index
    return len(tokens) - 1


def _matching_paren(tokens: list[Token], open_index: int) -> int:
    depth = 0
    for index in range(open_index, len(tokens)):
        text = tokens[index].text
        if text == "(":
            depth += 1
        elif text == ")":
            depth -= 1
            if depth == 0:
                return index
    return len(tokens) - 1


def _declaration_head(tokens: list[Token]) -> int:
    """Index of the first token after the member's modifiers and annotations."""
    index = 0
    while index < len(tokens):
        token = tokens[index]
        if token.text in MODIFIERS:
            index += 1
            continue
        if token.text == "@" and index + 1 < len(tokens) and tokens[index + 1].text in TYPE_KEYWORDS:
            break  # '@interface' is the declaration, not an annotation
        if token.text == "@" and index + 1 < len(tokens):
            index += 2
            if index < len(tokens) and tokens[index].text == "(":
                index = _matching_paren(tokens, index) + 1
            continue
        break
    return index


def _member_key(tokens: list[Token]) -> str:
    # A nested type is keyed by its name, before the parameter rule below can
    # mistake a record's component list for a method signature.
    head = _declaration_head(tokens)
    if head < len(tokens) and tokens[head].text in TYPE_KEYWORDS:
        if head + 1 < len(tokens) and tokens[head + 1].kind == "ident":
            return f"type {tokens[head + 1].text}"
    if head + 1 < len(tokens) and tokens[head].text == "@" and tokens[head + 1].text == "interface":
        if head + 2 < len(tokens) and tokens[head + 2].kind == "ident":
            return f"type {tokens[head + 2].text}"
    if tokens and tokens[0].text in ("{", "static"):
        return "initializer"
    depth = 0
    first_paren = None
    first_assign = None
    for index in range(head, len(tokens)):
        token = tokens[index]
        if token.text in "([{":
            if token.text == "(" and depth == 0 and first_paren is None:
                first_paren = index
            depth += 1
        elif token.text in ")]}":
            depth -= 1
        elif token.text == "=" and depth == 0 and first_assign is None:
            first_assign = index
    # A method's parameter list comes before any '=', so a field initialiser's
    # call can never be mistaken for a signature.
    if first_paren is not None and (first_assign is None or first_paren < first_assign):
        name = tokens[first_paren - 1].text if first_paren else "?"
        close = _matching_paren(tokens, first_paren)
        params = "".join(item.text for item in tokens[first_paren + 1:close])
        return f"{name}({params})"
    # A field's name is the identifier before its initialiser, not one inside it.
    cut = first_assign if first_assign is not None else len(tokens)
    for before in range(cut - 1, -1, -1):
        if tokens[before].kind == "ident":
            return f"field {tokens[before].text}"
    return "member"


def _split_members(source: str, tokens: list[Token], body_open: int,
                   body_close: int) -> tuple[list[Member], int]:
    """Split a type body into member slices, keeping comments between them.

    A slice starts where the previous one ended, so javadoc and line comments
    that sit above a member travel with it.
    """
    members: list[Member] = []
    cursor = tokens[body_open].end
    index = body_open + 1
    counts: dict[str, int] = {}
    while index < body_close:
        begin = index
        brace = 0
        paren = 0
        while index < body_close:
            text = tokens[index].text
            if text == "(":
                paren += 1
            elif text == ")":
                paren -= 1
            elif text == "{" and paren == 0:
                brace += 1
            elif text == "}" and paren == 0:
                brace -= 1
                if brace == 0:
                    index += 1
                    if index < body_close and tokens[index].text == ";":
                        index += 1  # field initialised with an anonymous class
                    break
            elif text == ";" and brace == 0 and paren == 0:
                index += 1
                break
            index += 1
        span = tokens[begin:index]
        if not span:
            break
        key = _member_key(span)
        counts[key] = counts.get(key, 0) + 1
        if counts[key] > 1:
            key = f"{key}#{counts[key]}"
        end = _slice_end(source, span[-1].end)
        members.append(Member(key=key, tokens=span, text=source[cursor:end]))
        cursor = end
    return members, cursor


def _declaration_start(tokens: list[Token], keyword_index: int) -> int:
    """Walk back over the modifiers and annotations of a type declaration."""
    start = keyword_index
    while start > 0:
        previous = tokens[start - 1]
        if previous.text in MODIFIERS:
            start -= 1
            continue
        if previous.text == ")":
            open_index = start - 1
            depth = 0
            while open_index >= 0:
                if tokens[open_index].text == ")":
                    depth += 1
                elif tokens[open_index].text == "(":
                    depth -= 1
                    if depth == 0:
                        break
                open_index -= 1
            if open_index > 0 and tokens[open_index - 1].kind == "ident":
                open_index -= 1  # the annotation's simple name
            if open_index > 0 and tokens[open_index - 1].text == "@":
                start = open_index - 1
                continue
            break
        if previous.kind == "ident" and start >= 2 and tokens[start - 2].text == "@":
            start -= 2
            continue
        if previous.text == "@":
            start -= 1  # the '@' of an '@interface' declaration
            continue
        break
    return start


def split_types(source: str) -> tuple[str, list[TypePart], str]:
    """Split a compilation unit into header, top-level types and trailer."""
    tokens = tokenize(source)
    parts: list[TypePart] = []
    index = 0
    first_keyword = None
    cursor = 0
    while index < len(tokens):
        token = tokens[index]
        if token.kind == "ident" and token.text in TYPE_KEYWORDS and index + 1 < len(tokens) \
                and tokens[index + 1].kind == "ident":
            name = tokens[index + 1].text
            brace = index + 1
            while brace < len(tokens) and tokens[brace].text != "{":
                if tokens[brace].text in (";", "="):
                    brace = -1
                    break
                brace += 1
            if brace < 0:
                index += 1
                continue
            close = _matching_brace(tokens, brace)
            declaration = _declaration_start(tokens, index)
            header_start = _line_start(source, tokens[declaration].start)
            header = source[header_start:tokens[brace].end]
            members, body_end = _split_members(source, tokens, brace, close)
            closer = source[body_end:tokens[close].end]
            if first_keyword is None:
                first_keyword = declaration
                cursor = header_start
            prefix = source[cursor:header_start]
            parts.append(
                TypePart(key=f"type {name}", header=header, members=members,
                         closer=closer, prefix=prefix)
            )
            cursor = tokens[close].end
            index = close + 1
            continue
        index += 1
    if not parts or first_keyword is None:
        return source, [], ""
    header_end = _line_start(source, tokens[first_keyword].start)
    return source[:header_end], parts, source[cursor:]


def split_imports(header: str) -> tuple[str, list[str], str]:
    """Split the header into text before the imports, the imports, text after."""
    before: list[str] = []
    imports: list[str] = []
    after: list[str] = []
    seen_import = False
    for line in header.splitlines(keepends=True):
        if line.strip().startswith("import "):
            imports.append(line if line.endswith("\n") else line + "\n")
            seen_import = True
        elif seen_import:
            after.append(line)
        else:
            before.append(line)
    return "".join(before), imports, "".join(after)


def _import_name(statement: str) -> str:
    return statement.strip()[len("import "):].rstrip(";").strip()


def merge_imports(target: list[str], patched: list[str],
                  info: MergeInfo | None = None) -> list[str]:
    """Union of both import lists, one binding per simple name.

    When the two sides bind the same simple name to different classes, the 26.3
    import wins and the substitution is recorded: silently rebinding a name is
    how a repaired file ends up type-checking against the wrong class.
    """
    merged = list(target)
    taken: dict[str, str] = {}
    for statement in target:
        name = _import_name(statement)
        if not name.startswith("static "):
            taken[name.rsplit(".", 1)[-1]] = name
    for statement in patched:
        if statement in merged:
            continue
        name = _import_name(statement)
        if name.startswith("static "):
            merged.append(statement)
            continue
        simple = name.rsplit(".", 1)[-1]
        if simple in taken:
            if info is not None and taken[simple] != name:
                info.imports_replaced.append(f"{simple}: {name} -> {taken[simple]}")
            continue
        taken[simple] = name
        merged.append(statement)
    return merged


def merge_members(target: list[Member], base: list[Member], patched: list[Member],
                  info: MergeInfo, prefix: str) -> list[Member]:
    """Three-way merge of one member list; 26.3 order wins.

    A member both sides changed keeps the 26.3 text and is reported as
    conceded: the port keeps a list of the members that still need hand porting
    instead of emitting a file whose two halves do not belong together.
    """
    base_by_key = {member.key: member for member in base}
    patched_by_key = {member.key: member for member in patched}
    target_keys = {member.key for member in target}
    merged: list[Member] = []
    for member in target:
        other = patched_by_key.get(member.key)
        ancestor = base_by_key.get(member.key)
        if other is None:
            if ancestor is not None:
                # Eaglercraft deleted this member, but 26.3 still declares and
                # uses it. Keeping 26.3's copy is what makes the callers it
                # already has in this file type-check, and the member is 26.3's
                # own text, so it stays consistent with the rest of the tree.
                info.dropped.append(f"{prefix}{member.key}")
            merged.append(member)
            continue
        if ancestor is not None and other.norm == ancestor.norm:
            merged.append(member)
        elif ancestor is not None and member.norm == ancestor.norm:
            merged.append(other)
            info.patched_members += 1
        elif member.norm == other.norm:
            merged.append(member)
        else:
            merged.append(member)
            info.conceded.append(f"{prefix}{member.key}")

    surviving = {member.key: index for index, member in enumerate(merged)}
    anchored: dict[int, list[Member]] = {}
    for position, member in enumerate(patched):
        if member.key in target_keys:
            continue
        if member.key in base_by_key:
            # Eaglercraft kept a member 26.3 removed: the removal wins, which is
            # the same choice a line merge makes for a deleted hunk.
            info.dropped.append(f"{prefix}{member.key}")
            continue
        info.added.append(f"{prefix}{member.key}")
        anchor = -1
        for before in range(position - 1, -1, -1):
            if patched[before].key in surviving:
                anchor = surviving[patched[before].key]
                break
        anchored.setdefault(anchor + 1, []).append(member)
    rebuilt: list[Member] = []
    for index in range(len(merged) + 1):
        rebuilt.extend(anchored.get(index, []))
        if index < len(merged):
            rebuilt.append(merged[index])
    return rebuilt


def _render_type(part: TypePart) -> str:
    body = "".join(member.text for member in part.members)
    return part.prefix + part.header + body + part.closer


def reconcile(target: str, base: str, patched: str) -> tuple[str, MergeInfo]:
    """Merge `target` and `patched` against `base` at member granularity."""
    info = MergeInfo()
    target_header, target_types, target_trailer = split_types(target)
    base_header, base_types, _ = split_types(base)
    patched_header, patched_types, _ = split_types(patched)
    if not target_types or not patched_types:
        return target, info

    base_types_by_key = {part.key: part for part in base_types}
    patched_types_by_key = {part.key: part for part in patched_types}
    before, target_imports, after = split_imports(target_header)
    _, patched_imports, _ = split_imports(patched_header)

    output: list[TypePart] = []
    for part in target_types:
        other = patched_types_by_key.get(part.key)
        ancestor = base_types_by_key.get(part.key)
        if other is None or ancestor is None:
            output.append(part)
            continue
        header = part.header
        if part.header == ancestor.header and other.header != ancestor.header:
            header = other.header
        elif part.header != ancestor.header and other.header != ancestor.header \
                and part.header != other.header:
            info.conceded.append(f"{part.key} (declaration)")
        members = merge_members(part.members, ancestor.members, other.members, info,
                                prefix=f"{part.key} ")
        output.append(TypePart(key=part.key, header=header, members=members,
                               closer=part.closer, prefix=part.prefix))

    known = {part.key for part in target_types}
    for part in patched_types:
        if part.key not in known and base_types_by_key.get(part.key) is None:
            output.append(part)

    imports = merge_imports(target_imports, patched_imports, info)
    text = (
        before
        + "".join(imports)
        + after
        + "".join(_render_type(part) for part in output)
        + target_trailer
    )
    return text, info


def reconcile_checked(target: str, base: str, patched: str) -> tuple[str | None, MergeInfo, str]:
    """Reconcile three files and verify the result parses.

    Returns (text, info, reason); `text` is None when the merge failed or its
    result is unbalanced, so every caller falls back the same way.
    """
    try:
        text, info = reconcile(target, base, patched)
    except Exception as error:  # a splitter miss must not stop the caller
        return None, MergeInfo(), f"{type(error).__name__}: {error}"
    ok, reason = check_balance(text)
    if not ok:
        return None, info, reason
    return text, info, ""
