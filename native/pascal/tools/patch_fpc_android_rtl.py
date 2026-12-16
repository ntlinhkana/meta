#!/usr/bin/env python3
"""Apply minimal deterministic Android API 26-36 safety patches to isolated FPC 3.2.4 source tree."""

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

    marker_slim = "{ Meta Android v4 slim init }"
    if marker_slim not in txt:
        old_init = (
            "  { Setup heap }\n"
            "  InitHeap;\n"
            "  SysInitExceptions;\n"
            "  initunicodestringmanager;\n"
            "  { Setup stdin, stdout and stderr }\n"
            "  SysInitStdIO;\n"
            "  { Arguments }\n"
            "  SysInitExecPath;\n"
            "  { Reset IO Error }\n"
            "  InOutRes:=0;\n"
            "  { threading }\n"
            "  InitSystemThreads;\n"
            "  { dynamic libraries }\n"
            "  InitSystemDynLibs;\n"
            "{$ifdef android}\n"
            "  InitAndroid;\n"
            "{$endif android}"
        )
        new_init = (
            f"  {marker_slim}\n"
            "{$ifndef android}\n"
            "  { Setup heap }\n"
            "  InitHeap;\n"
            "  SysInitExceptions;\n"
            "  initunicodestringmanager;\n"
            "  { Setup stdin, stdout and stderr }\n"
            "  SysInitStdIO;\n"
            "  { Arguments }\n"
            "  SysInitExecPath;\n"
            "  { Reset IO Error }\n"
            "  InOutRes:=0;\n"
            "  { threading }\n"
            "  InitSystemThreads;\n"
            "  { dynamic libraries }\n"
            "  InitSystemDynLibs;\n"
            "{$endif android}"
        )
        old_init_crlf = old_init.replace("\n", "\r\n")
        if old_init in txt:
            txt = txt.replace(old_init, new_init, 1)
        elif old_init_crlf in txt:
            txt = txt.replace(old_init_crlf, new_init.replace("\n", "\r\n"), 1)
        else:
            raise RuntimeError(f"RTL init block not found in {p}")

    p.write_text(txt, encoding="utf-8")


def patch_sysandroid(src_root: pathlib.Path) -> None:
    p = src_root / "rtl" / "android" / "sysandroid.inc"
    txt = p.read_text(encoding="utf-8")

    marker = "{ Meta Android Scudo/MTE-safe CommonMainAndroid }"
    if marker not in txt:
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

    marker_lib = "{ Meta Android v4 slim lib startup }"
    if marker_lib not in txt:
        lib_start_anchor = "procedure AndroidLibStart; cdecl; [public, alias:'FPC_LIB_START_ANDROID'];"
        lib_end_anchor = "// ************* JNI init"
        ls_idx = txt.find(lib_start_anchor)
        le_idx = txt.find(lib_end_anchor)
        if ls_idx == -1 or le_idx == -1 or le_idx <= ls_idx:
            raise RuntimeError(f"AndroidLibStart boundaries not found in {p}")
        lib_replacement = (
            f"{lib_start_anchor}\n"
            f"{marker_lib}\n"
            "begin\n"
            "  CommonMainAndroid;\n"
            "  LibMainAndroid;\n"
            "  atexit(@lib_exit);\n"
            "end;\n\n"
        )
        txt = txt[:ls_idx] + lib_replacement + txt[le_idx:]

    marker_init = "{ Meta Android v4 no-syslog init }"
    if marker_init not in txt:
        init_anchor = "procedure InitAndroid;"
        ia_idx = txt.find(init_anchor)
        if ia_idx == -1:
            raise RuntimeError(f"InitAndroid not found in {p}")
        init_replacement = (
            "procedure InitAndroid;\n"
            f"{marker_init}\n"
            "begin\n"
            "end;\n"
        )
        txt = txt[:ia_idx] + init_replacement

    p.write_text(txt, encoding="utf-8")


def patch_system_inc(src_root: pathlib.Path) -> None:
    p = src_root / "rtl" / "inc" / "system.inc"
    txt = p.read_text(encoding="utf-8")

    marker = "{ Meta Android v4 slim InternalExit }"
    if marker not in txt:
        old_console = (
            "{$ifndef EMBEDDED}\n"
            "  { Show runtime error and exit }\n"
            "  if WriteErrorsToStdErr then\n"
            "    pstdout:=@stderr\n"
            "  else\n"
            "    pstdout:=@stdout;\n"
            "  If erroraddr<>nil Then\n"
            "   Begin\n"
            "     Writeln(pstdout^,'Runtime error ',Errorcode,' at $',hexstr(erroraddr));\n"
            "     { to get a nice symify }\n"
            "     Writeln(pstdout^,BackTraceStrFunc(Erroraddr));\n"
            "     dump_stack(pstdout^,ErrorBase,ErrorAddr);\n"
            "     Writeln(pstdout^,'');\n"
            "   End;\n"
            "  SysFlushStdIO;\n"
            "{$endif EMBEDDED}"
        )
        new_console = (
            "{$ifndef EMBEDDED}\n"
            f"{marker}\n"
            "{$ifndef android}\n"
            "  { Show runtime error and exit }\n"
            "  if WriteErrorsToStdErr then\n"
            "    pstdout:=@stderr\n"
            "  else\n"
            "    pstdout:=@stdout;\n"
            "  If erroraddr<>nil Then\n"
            "   Begin\n"
            "     Writeln(pstdout^,'Runtime error ',Errorcode,' at $',hexstr(erroraddr));\n"
            "     { to get a nice symify }\n"
            "     Writeln(pstdout^,BackTraceStrFunc(Erroraddr));\n"
            "     dump_stack(pstdout^,ErrorBase,ErrorAddr);\n"
            "     Writeln(pstdout^,'');\n"
            "   End;\n"
            "  SysFlushStdIO;\n"
            "{$endif android}\n"
            "{$endif EMBEDDED}"
        )
        old_console_crlf = old_console.replace("\n", "\r\n")
        if old_console in txt:
            txt = txt.replace(old_console, new_console, 1)
        elif old_console_crlf in txt:
            txt = txt.replace(old_console_crlf, new_console.replace("\n", "\r\n"), 1)
        else:
            raise RuntimeError(f"InternalExit console block not found in {p}")

        old_cmdline = (
            "{$ifdef LINUX}\n"
            "  {sysfreemem already checks for nil}\n"
            "  { Do not try to do anything if the heap manager already reported an error }\n"
            "  if (errorcode<>203) and (errorcode<>204) then\n"
            "    sysfreemem(calculated_cmdline);\n"
            "{$endif}"
        )
        new_cmdline = (
            "{$if defined(LINUX) and not defined(android)}\n"
            "  {sysfreemem already checks for nil}\n"
            "  { Do not try to do anything if the heap manager already reported an error }\n"
            "  if (errorcode<>203) and (errorcode<>204) then\n"
            "    sysfreemem(calculated_cmdline);\n"
            "{$endif}"
        )
        old_cmdline_crlf = old_cmdline.replace("\n", "\r\n")
        if old_cmdline in txt:
            txt = txt.replace(old_cmdline, new_cmdline, 1)
        elif old_cmdline_crlf in txt:
            txt = txt.replace(old_cmdline_crlf, new_cmdline.replace("\n", "\r\n"), 1)
        else:
            raise RuntimeError(f"InternalExit Linux cmdline block not found in {p}")

        old_heap = (
            "{$ifndef FPC_NO_DEFAULT_HEAP}\n"
            "  FinalizeHeap;\n"
            "{$endif not FPC_NO_DEFAULT_HEAP}"
        )
        new_heap = (
            "{$ifndef FPC_NO_DEFAULT_HEAP}\n"
            "{$ifndef android}\n"
            "  FinalizeHeap;\n"
            "{$endif android}\n"
            "{$endif not FPC_NO_DEFAULT_HEAP}"
        )
        old_heap_crlf = old_heap.replace("\n", "\r\n")
        if old_heap in txt:
            assert txt.count(old_heap) == 1, f"Expected unique FinalizeHeap block in {p}"
            txt = txt.replace(old_heap, new_heap, 1)
        elif old_heap_crlf in txt:
            assert txt.count(old_heap_crlf) == 1, f"Expected unique FinalizeHeap block in {p}"
            txt = txt.replace(old_heap_crlf, new_heap.replace("\n", "\r\n"), 1)
        else:
            raise RuntimeError(f"InternalExit FinalizeHeap block not found in {p}")

    marker_err = "{ Meta Android v4 slim HandleErrorAddrFrame }"
    if marker_err not in txt:
        old_err = (
            "{$ifdef FPC_HAS_FEATURE_EXCEPTIONS}\n"
            "  if ExceptAddrStack <> nil then\n"
            "    raise TObject(nil) at addr,frame;\n"
            "{$endif FPC_HAS_FEATURE_EXCEPTIONS}"
        )
        new_err = (
            "{$ifdef FPC_HAS_FEATURE_EXCEPTIONS}\n"
            f"  {marker_err}\n"
            "{$ifndef android}\n"
            "  if ExceptAddrStack <> nil then\n"
            "    raise TObject(nil) at addr,frame;\n"
            "{$endif android}\n"
            "{$endif FPC_HAS_FEATURE_EXCEPTIONS}"
        )
        old_err_crlf = old_err.replace("\n", "\r\n")
        if old_err in txt:
            txt = txt.replace(old_err, new_err, 1)
        elif old_err_crlf in txt:
            txt = txt.replace(old_err_crlf, new_err.replace("\n", "\r\n"), 1)
        else:
            raise RuntimeError(f"HandleErrorAddrFrame exception block not found in {p}")

    p.write_text(txt, encoding="utf-8")


def patch_objpas(src_root: pathlib.Path) -> None:
    p = src_root / "rtl" / "objpas" / "objpas.pp"
    txt = p.read_text(encoding="utf-8")

    marker = "{ Meta Android v4 slim ObjPas finalization }"
    if marker in txt:
        return

    old_fin = "finalization\n  FinalizeResourceTables;"
    new_fin = (
        "finalization\n"
        f"  {marker}\n"
        "{$ifndef android}\n"
        "  FinalizeResourceTables;\n"
        "{$endif android}"
    )
    old_fin_crlf = old_fin.replace("\n", "\r\n")
    if old_fin in txt:
        txt = txt.replace(old_fin, new_fin, 1)
    elif old_fin_crlf in txt:
        txt = txt.replace(old_fin_crlf, new_fin.replace("\n", "\r\n"), 1)
    else:
        raise RuntimeError(f"ObjPas FinalizeResourceTables block not found in {p}")

    p.write_text(txt, encoding="utf-8")


def main() -> None:
    if len(sys.argv) != 2:
        raise RuntimeError("Usage: patch_fpc_android_rtl.py <fpc_source_root>")
    src_root = pathlib.Path(sys.argv[1])
    patch_agarmgas(src_root)
    patch_linux_system(src_root)
    patch_sysandroid(src_root)
    patch_system_inc(src_root)
    patch_objpas(src_root)
    print(f"[OK] Patched FPC Android RTL sources under {src_root}")


if __name__ == "__main__":
    main()
