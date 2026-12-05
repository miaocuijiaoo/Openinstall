SKIPUNZIP=0
ui_print "- Installing Openinstall as the system PackageInstaller"
set_perm_recursive "$MODPATH/system" 0 0 0755 0644
