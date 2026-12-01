# Prevents system sleep only while this process runs (no persistent power-setting change).
param([int]$Minutes = 60)
$sig = '[DllImport("kernel32.dll")] public static extern uint SetThreadExecutionState(uint esFlags);'
$k = Add-Type -MemberDefinition $sig -Name Power -Namespace Win32 -PassThru
# ES_CONTINUOUS | ES_SYSTEM_REQUIRED
$null = $k::SetThreadExecutionState([uint32]"0x80000001")
Start-Sleep -Seconds ($Minutes * 60)
