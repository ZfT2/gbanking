Option Explicit

Dim shell, files, scriptDirectory, batchFile, command, exitCode
Set shell = CreateObject("WScript.Shell")
Set files = CreateObject("Scripting.FileSystemObject")
scriptDirectory = files.GetParentFolderName(WScript.ScriptFullName)
batchFile = files.BuildPath(scriptDirectory, "gbanking.bat")
shell.Environment("PROCESS")("GBANKING_GUI_START") = "1"
command = """" & shell.ExpandEnvironmentStrings("%ComSpec%") & """ /d /c """ & """" & batchFile & """" & """"
exitCode = shell.Run(command, 0, True)
If exitCode <> 0 Then
    MsgBox "GBanking konnte nicht gestartet werden oder wurde mit einem Fehler beendet." & vbCrLf & _
        "Bitte pruefen Sie Java 17 oder neuer (64-Bit x86) und die Protokolldatei im Benutzerverzeichnis." & vbCrLf & _
        "Fuer weitere Informationen starten Sie bin\gbanking.bat.", vbExclamation, "GBanking"
End If
WScript.Quit exitCode
