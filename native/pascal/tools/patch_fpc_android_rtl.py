#!/usr/bin/env python3
"""Apply minimal deterministic Android API 26-36 safety patches to isolated FPC 3.2.2 source tree."""

import pathlib
import sys


def patch_agarmgas(src_root: pathlib.Path) -> None:
    p = src_root / "compiler" / "arm" / "agarmgas.pas"
    txt = p.read_text(encoding="utf-8")
    old = "if GenerateThumb2Code then"
    new = "if GenerateThumb2Code or (target_info.system = system_arm_android) then"
    if new not in txt:
        assert old in txt, f"Expected pattern missing in {p}"
        txt = txt.replace(old, new, 1)
        p.write_text(txt, encoding="utf-8")


def patch_linux_system(src_root: pathlib.Path) -> None:
    p = src_root / "rtl" / "linux" / "system.pp"
    txt = p.read_text(encoding="utf-8")

    marker_stk = "{$ifdef android} exit(stklen); {$endif}"
    if marker_stk not in txt:
        old_stk = "function CheckInitialStkLen(stklen : SizeUInt) : SizeUInt;\nvar\n  limits : TRLimit;\n  success : boolean;\nbegin\n  success := false;"
        new_stk = (
            "function CheckInitialStkLen(stklen : SizeUInt) : SizeUInt;\n"
            "var\n  limits : TRLimit;\n  success : boolean;\nbegin\n"
            f"  {marker_stk}\n"
            "  success := false;"
        )
        old_stk_crlf = old_stk.replace("\n", "\r\n")
        if old_stk in txt:
            txt = txt.replace(old_stk, new_stk, 1)
        elif old_stk_crlf in txt:
            txt = txt.replace(old_stk_crlf, new_stk.replace("\n", "\r\n"), 1)
        else:
            raise RuntimeError(f"CheckInitialStkLen block not found in {p}")

    marker_sig = "{$ifndef android} InstallSignals; {$endif}"
    if marker_sig not in txt:
        old_sig = "  InstallSignals;"
        assert old_sig in txt, f"InstallSignals call not found in {p}"
        txt = txt.replace(old_sig, f"  {marker_sig}", 1)

    marker_restore = "{$ifndef android} if IsLibrary then RestoreOldSignalHandlers; {$endif}"
    if marker_restore not in txt:
        old_restore = "  if IsLibrary then\n    RestoreOldSignalHandlers;"
        old_restore_crlf = old_restore.replace("\n", "\r\n")
        if old_restore in txt:
            txt = txt.replace(old_restore, f"  {marker_restore}", 1)
        elif old_restore_crlf in txt:
            txt = txt.replace(old_restore_crlf, f"  {marker_restore}", 1)
        else:
            raise RuntimeError(f"RestoreOldSignalHandlers block not found in {p}")

    p.write_text(txt, encoding="utf-8")


def patch_sysandroid(src_root: pathlib.Path) -> None:
    p = src_root / "rtl" / "android" / "sysandroid.inc"
    txt = p.read_text(encoding="utf-8")

    marker = "{ Meta Android Scudo/MTE-safe CommonMainAndroid }"
    if marker in txt:
        return

    start_anchor = "procedure CommonMainAndroid;"
    end_anchor = "// ************* Program startup code"
    s_idx = txt.find(start_anchor)
    e_idx = txt.find(end_anchor)
    if s_idx == -1 or e_idx == -1 or e_idx <= s_idx:
        raise RuntimeError(f"CommonMainAndroid boundaries not found in {p}")

    replacement = (
        "procedure CommonMainAndroid;\n"
        f"{marker}\n"
        "const\n"
        "  EmptyEnv: array[0..2] of PAnsiChar = (nil, nil, nil);\n"
        "  EmptyCmdLine: array[0..0] of PAnsiChar = ( '' );\n"
        "var\n"
        "  p: PPAnsiChar;\n"
        "begin\n"
        "  __stkptr:=pointer(ptruint(Sptr) or $FFFF);\n"
        "  p:=_environ;\n"
        "  if p = nil then\n"
        "    operatingsystem_parameter_envp:=@EmptyEnv\n"
        "  else\n"
        "    operatingsystem_parameter_envp:=p;\n"
        "  operatingsystem_parameter_argc:=1;\n"
        "  operatingsystem_parameter_argv:=@EmptyCmdLine;\n"
        "end;\n\n"
    )
    txt = txt[:s_idx] + replacement + txt[e_idx:]
    p.write_text(txt, encoding="utf-8")


def main() -> None:
    if len(sys.argv) != 2:
        raise RuntimeError("Usage: patch_fpc_android_rtl.py <fpc_source_root>")
    src_root = pathlib.Path(sys.argv[1])
    patch_agarmgas(src_root)
    patch_linux_system(src_root)
    patch_sysandroid(src_root)
    print(f"[OK] Patched FPC Android RTL sources under {src_root}")


if __name__ == "__main__":
    main()
