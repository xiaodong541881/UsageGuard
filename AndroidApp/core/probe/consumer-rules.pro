# The daemon is started by name through app_process.
-keep class com.usageguard.core.probe.ProbeMain { public static void main(java.lang.String[]); }
-keep class com.guard.ipc.probe.IProbeService { *; }
-keep class com.guard.ipc.probe.IProbeService$* { *; }
