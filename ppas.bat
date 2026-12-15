@echo off
SET THEFILE=meta_sha256
echo Assembling %THEFILE%
D:\meta-ios\native\pascal\toolchain\fpc-3.2.4-win\bin\x86_64-win64\as.exe --64 -o C:\Users\spa.halong\.gemini\antigravity\brain\ec844f48-a93f-4dfa-9097-01431658b985\scratch\asm_check3\meta_sha256.o   C:\Users\spa.halong\.gemini\antigravity\brain\ec844f48-a93f-4dfa-9097-01431658b985\scratch\asm_check3\meta_sha256.s
if errorlevel 1 goto asmend
SET THEFILE=meta_pow
echo Assembling %THEFILE%
D:\meta-ios\native\pascal\toolchain\fpc-3.2.4-win\bin\x86_64-win64\as.exe --64 -o C:\Users\spa.halong\.gemini\antigravity\brain\ec844f48-a93f-4dfa-9097-01431658b985\scratch\asm_check3\meta_pow.o   C:\Users\spa.halong\.gemini\antigravity\brain\ec844f48-a93f-4dfa-9097-01431658b985\scratch\asm_check3\meta_pow.s
if errorlevel 1 goto asmend
SET THEFILE=meta_fuzzy_core
echo Assembling %THEFILE%
D:\meta-ios\native\pascal\toolchain\fpc-3.2.4-win\bin\x86_64-win64\as.exe --64 -o C:\Users\spa.halong\.gemini\antigravity\brain\ec844f48-a93f-4dfa-9097-01431658b985\scratch\asm_check3\meta_fuzzy_core.o   C:\Users\spa.halong\.gemini\antigravity\brain\ec844f48-a93f-4dfa-9097-01431658b985\scratch\asm_check3\meta_fuzzy_core.s
if errorlevel 1 goto asmend
SET THEFILE=meta_fuzzy_tags
echo Assembling %THEFILE%
D:\meta-ios\native\pascal\toolchain\fpc-3.2.4-win\bin\x86_64-win64\as.exe --64 -o C:\Users\spa.halong\.gemini\antigravity\brain\ec844f48-a93f-4dfa-9097-01431658b985\scratch\asm_check3\meta_fuzzy_tags.o   C:\Users\spa.halong\.gemini\antigravity\brain\ec844f48-a93f-4dfa-9097-01431658b985\scratch\asm_check3\meta_fuzzy_tags.s
if errorlevel 1 goto asmend
SET THEFILE=meta_fuzzy_galleries
echo Assembling %THEFILE%
D:\meta-ios\native\pascal\toolchain\fpc-3.2.4-win\bin\x86_64-win64\as.exe --64 -o C:\Users\spa.halong\.gemini\antigravity\brain\ec844f48-a93f-4dfa-9097-01431658b985\scratch\asm_check3\meta_fuzzy_galleries.o   C:\Users\spa.halong\.gemini\antigravity\brain\ec844f48-a93f-4dfa-9097-01431658b985\scratch\asm_check3\meta_fuzzy_galleries.s
if errorlevel 1 goto asmend
SET THEFILE=meta_pascal_capi
echo Assembling %THEFILE%
D:\meta-ios\native\pascal\toolchain\fpc-3.2.4-win\bin\x86_64-win64\as.exe --64 -o C:\Users\spa.halong\.gemini\antigravity\brain\ec844f48-a93f-4dfa-9097-01431658b985\scratch\asm_check3\meta_pascal_capi.o   C:\Users\spa.halong\.gemini\antigravity\brain\ec844f48-a93f-4dfa-9097-01431658b985\scratch\asm_check3\meta_pascal_capi.s
if errorlevel 1 goto asmend
goto end
:asmend
echo An error occurred while assembling %THEFILE%
goto end
:linkend
echo An error occurred while linking %THEFILE%
:end
