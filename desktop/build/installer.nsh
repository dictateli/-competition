!macro customInit
  SetShellVarContext current
  ReadRegStr $R0 HKCU "${INSTALL_REGISTRY_KEY}" InstallLocation
  IfFileExists "$R0\resources\backend-dist\data\heliu.mv.db" heliu_backup
  ReadRegStr $R0 HKLM "${INSTALL_REGISTRY_KEY}" InstallLocation
  IfFileExists "$R0\resources\backend-dist\data\heliu.mv.db" heliu_backup heliu_backup_done
heliu_backup:
  StrCpy $R1 "$APPDATA\heliu-ai-desktop\v103-backup"
  IfFileExists "$R0\resources\backend-dist\data\heliu.lock.db" heliu_backup_locked
  CreateDirectory "$R1"
  GetTempFileName $R2 "$R1"
  Delete "$R2"
  CreateDirectory "$R2"
  ClearErrors
  CopyFiles /SILENT "$R0\resources\backend-dist\data" "$R2"
  IfErrors heliu_backup_failed
  IfFileExists "$R2\data\heliu.mv.db" 0 heliu_backup_failed
  IfFileExists "$R1\data\heliu.mv.db" heliu_backup_done
  ClearErrors
  Rename "$R2\data" "$R1\data"
  IfErrors heliu_backup_failed
  RMDir "$R2"
  Goto heliu_backup_done
heliu_backup_locked:
  MessageBox MB_OK "请先关闭旧版合流 AI，待账号库关闭后重新安装。" /SD IDOK
  Abort
heliu_backup_failed:
  MessageBox MB_OK "未能备份旧版账号库。请检查磁盘空间与目录权限后重新安装。" /SD IDOK
  Abort
heliu_backup_done:
  ${If} $installMode == "all"
    SetShellVarContext all
  ${EndIf}
!macroend
