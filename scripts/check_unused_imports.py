#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""未使用 import 检查：KOiL 的 app/src/**/*.kt。

为什么需要它：
    Kotlin 编译器**不报**未使用的 import（实测 :app:compileDebugKotlin 对一条凭空
    插入的 `import kotlin.math.abs` 一声不响），IDE 的灰色提示又只存在于开发机上。
    于是死 import 只能靠人改代码时顺手清，稍不留神就沉淀回仓库——它不影响编译，
    没有编译器兜底，本质上和三语缺 key 一样是「静默劣化」。

检查什么（一条）：import 的符号在**剥掉注释后**的代码里是否真的被引用。
    - 字符串与模板**原样保留**：`"¥${NumberFormat.measure(it)}"` 里是真使用。
      （第一版把字符串一并剥掉，全仓误报 718 条，整条口径废弃。）
    - 注释与 KDoc 不参与判定：注释里提到某个名字不构成编译依赖。KDoc 若用
      `[Name]` 链接指向被删的 import，链接会失效，属编辑层面的事，不在此闸门。

不做的事（避免误报）：
    - 通配 import（`import a.b.*`）一律跳过——无法静态判定。
    - operator / 委托等「名字不出现但必须 import」的符号，不按名字判定，按语义判定：
        * `getValue`：文件里得有 `val|var ... by` 委托；
        * `setValue`：文件里得有 `var ... by` 委托；
        * 其余 operator 名（`plus` / `get` / `contains` / `component1` …）：直接放过。
      这类符号靠「operator 约定」被调用，名字在源码里根本不出现，按名字扫必误报。

用法：
    python3 scripts/check_unused_imports.py             # 检查，有死 import 则退出码 1
    python3 scripts/check_unused_imports.py --fix       # 就地删除
    python3 scripts/check_unused_imports.py --self-test # 演练「坏了会不会报」
"""

from __future__ import annotations

import argparse
import re
import sys
import tempfile
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
SRC_ROOT = REPO_ROOT / "app" / "src"

IMPORT_PREFIX = "import "

# 名字不出现、但靠 operator 约定被调用，必须 import。
DELEGATE_OPERATORS = ("getValue", "setValue")
OPAQUE_OPERATORS = frozenset(
    {
        "provideDelegate",
        "plus",
        "minus",
        "times",
        "div",
        "rem",
        "plusAssign",
        "minusAssign",
        "timesAssign",
        "divAssign",
        "remAssign",
        "get",
        "set",
        "contains",
        "invoke",
        "rangeTo",
        "rangeUntil",
        "compareTo",
        "iterator",
        "next",
        "hasNext",
        "component1",
        "component2",
        "component3",
        "component4",
        "component5",
        "unaryPlus",
        "unaryMinus",
        "not",
        "inc",
        "dec",
    }
)

DELEGATE_ANY_RE = re.compile(r"\b(?:val|var)\s+\w+\s*(?::\s*\S+\s*)?by\s")
DELEGATE_VAR_RE = re.compile(r"\bvar\s+\w+\s*(?::\s*\S+\s*)?by\s")


def strip_comments(src: str) -> str:
    """剥掉 // 与 /* */（含 KDoc），保留字符串、字符字面量与字符串模板。

    不能用正则一把梭：`"https://…"` 里的 `//` 会被当成注释起点，从那里开始
    整行后续代码（乃至后面整个文件）都被吞掉，进而把活 import 判成死。
    """
    out: list[str] = []
    i, n, state = 0, len(src), "code"
    while i < n:
        ch = src[i]
        if state == "code":
            if src.startswith('"""', i):
                state = "triple"
                out.append('"""')
                i += 3
                continue
            if src.startswith('//', i):
                state = "line_comment"
                i += 2
                continue
            if src.startswith('/*', i):
                state = "block_comment"
                i += 2
                continue
            out.append(ch)
            i += 1
        elif state == "triple":
            if src.startswith('"""', i):
                state = "code"
                out.append('"""')
                i += 3
                continue
            out.append(ch)
            i += 1
        elif state == "line_comment":
            if ch == "\n":
                state = "code"
                out.append(ch)
            i += 1
        elif state == "block_comment":
            if src.startswith("*/", i):
                state = "code"
                i += 2
                continue
            i += 1
        else:  # string / char
            if ch == "\\":
                out.append(src[i : i + 2])
                i += 2
                continue
            if ch == state:
                state = "code"
            out.append(ch)
            i += 1
            continue
        if state == "code" and ch == '"':
            state = "string"
        elif state == "code" and ch == "'":
            state = "char"
    return "".join(out)


def imported_name(spec: str) -> str | None:
    """`a.b.Foo as Bar` → Bar；`a.b.Foo` → Foo；`a.b.*` → None。"""
    if spec.endswith("*"):
        return None
    match = re.match(r"([^\s]+)(?:\s+as\s+(\w+))?", spec)
    if not match:
        return None
    alias = match.group(2)
    return alias or match.group(1).split(".")[-1]


def find_unused(src: str) -> list[tuple[int, str, str]]:
    """返回 [(行号, 完整 import 说明, 简单名)]，行号按 1 起。"""
    lines = src.split("\n")
    imports = [(idx + 1, line) for idx, line in enumerate(lines) if line.startswith(IMPORT_PREFIX)]
    if not imports:
        return []
    code = strip_comments("\n".join(line for line in lines if not line.startswith(IMPORT_PREFIX)))

    has_delegate = DELEGATE_ANY_RE.search(code) is not None
    has_var_delegate = DELEGATE_VAR_RE.search(code) is not None

    unused: list[tuple[int, str, str]] = []
    for lineno, line in imports:
        spec = line[len(IMPORT_PREFIX) :].strip()
        name = imported_name(spec)
        if name is None:
            continue
        if name == "getValue":
            if not has_delegate:
                unused.append((lineno, spec, name))
            continue
        if name == "setValue":
            if not has_var_delegate:
                unused.append((lineno, spec, name))
            continue
        if name in OPAQUE_OPERATORS:
            continue
        if not re.search(r"(?<![\w])" + re.escape(name) + r"\b", code):
            unused.append((lineno, spec, name))
    return unused


def iter_sources(root: Path):
    return sorted(root.rglob("*.kt"))


def scan(root: Path) -> list[tuple[Path, int, str, str]]:
    found: list[tuple[Path, int, str, str]] = []
    for path in iter_sources(root):
        for lineno, spec, name in find_unused(path.read_text(encoding="utf-8")):
            found.append((path, lineno, spec, name))
    return found


def apply_fix(root: Path) -> int:
    removed = 0
    for path in iter_sources(root):
        original = path.read_text(encoding="utf-8")
        lines = original.split("\n")
        dead_lines = {lineno for lineno, _, _ in find_unused(original)}
        if not dead_lines:
            continue
        kept = [line for idx, line in enumerate(lines, 1) if idx not in dead_lines]
        path.write_text("\n".join(kept), encoding="utf-8")
        removed += len(dead_lines)
    return removed


SELF_TEST_CASES = {
    "unused.kt": (
        """import androidx.compose.ui.unit.dp
import kotlin.math.abs
val x = 1
""",
        ["androidx.compose.ui.unit.dp", "kotlin.math.abs"],
    ),
    "used.kt": (
        """import androidx.compose.ui.unit.dp
import kotlin.math.abs
val x = 4.dp
val y = abs(1)
""",
        [],
    ),
    "template.kt": (
        """import com.llpop.koil.domain.logic.NumberFormat
val price = "¥${NumberFormat.measure(8.04)}/L"
""",
        [],
    ),
    "kdock_only.kt": (
        """import com.llpop.koil.ui.theme.KOiLType
/** 行高见 KOiLType.Metrics。 */
val x = 1
""",
        ["com.llpop.koil.ui.theme.KOiLType"],
    ),
    "delegate_val.kt": (
        """import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
val a by remember { mutableStateOf(0) }
""",
        ["androidx.compose.runtime.setValue"],
    ),
    "delegate_var.kt": (
        """import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
var a by mutableStateOf(0)
""",
        [],
    ),
    "alias_unused.kt": (
        """import com.llpop.koil.ui.theme.KOiLType as Type
val x = 1
""",
        ["com.llpop.koil.ui.theme.KOiLType as Type"],
    ),
    "alias_used.kt": (
        """import com.llpop.koil.ui.theme.KOiLType as Type
val x = Type.Metrics
""",
        [],
    ),
    "wildcard.kt": (
        """import kotlin.math.*
val x = 1
""",
        [],
    ),
    "url_string.kt": (
        """import kotlin.math.abs
val url = "https://example.com/a"
val y = abs(1)
""",
        [],
    ),
    "prefix_name.kt": (
        """import kotlin.math.abs
val absValue = 1
""",
        ["kotlin.math.abs"],
    ),
    "operator.kt": (
        """import androidx.compose.runtime.getValue
val a by remember { mutableStateOf(0) }
""",
        [],
    ),
}


def self_test() -> int:
    failures = 0
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        for filename, (body, expected) in SELF_TEST_CASES.items():
            (root / filename).write_text(body, encoding="utf-8")
            got = [spec for path, _, spec, _ in scan(root) if path.name == filename]
            if got != expected:
                failures += 1
                print(f"  ✗ {filename}: 期望 {expected}，实得 {got}")
            else:
                print(f"  ✓ {filename}")
            (root / filename).unlink()

        # --fix 必须只删死的那几行，活行一行不动
        fix_path = root / "fix.kt"
        fix_path.write_text(
            """import kotlin.math.abs
import kotlin.math.roundToInt
val x = roundToInt(1.0)
""",
            encoding="utf-8",
        )
        removed = apply_fix(root)
        left = fix_path.read_text(encoding="utf-8")
        if removed != 1 or "kotlin.math.abs" in left or "roundToInt" not in left:
            failures += 1
            print(f"  ✗ fix: removed={removed}, left={left!r}")
        else:
            print("  ✓ fix")

    if failures:
        print(f"自检失败 {failures} 项")
        return 1
    print(f"自检通过 {len(SELF_TEST_CASES) + 1} 项")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--fix", action="store_true", help="就地删除死 import")
    parser.add_argument("--self-test", action="store_true", help="演练检查器本身是否可靠")
    parser.add_argument("--root", default=str(SRC_ROOT), help="扫描根目录（默认 app/src）")
    args = parser.parse_args()

    if args.self_test:
        return self_test()

    root = Path(args.root)
    if not root.is_absolute():
        root = REPO_ROOT / root
    if not root.exists():
        print(f"扫描根目录不存在：{root}")
        return 2

    if args.fix:
        removed = apply_fix(root)
        print(f"已删除 {removed} 条死 import")
        return 0

    found = scan(root)
    if not found:
        print(f"未使用 import：0 条（扫描 {len(iter_sources(root))} 个 .kt）")
        return 0

    print(f"未使用 import：{len(found)} 条")
    for path, lineno, spec, name in found:
        print(f"  {path.relative_to(REPO_ROOT)}:{lineno}  {name}  <- {spec}")
    print("用 --fix 就地删除，或手工处理；闸门要求 0 条。")
    return 1


if __name__ == "__main__":
    sys.exit(main())
