package com.guard.ipc.probe;

import android.os.ParcelFileDescriptor;

/**
 * Shell-side collection service. Apart from protocolVersion(), every entry point is reserved for
 * the single app that owns this monitor instance.
 */
interface IProbeService {
    /** Version of this local IPC contract. */
    int protocolVersion();

    /** Lets a newly started app process re-establish ownership after the previous token died. */
    void attach(IBinder token);

    /**
     * Applies a JSON configuration: {"ops":[...],"calls":{...},"network":{...},"spool":{"limitMb":n}}.
     * The monitor keeps it across process restarts.
     */
    void configure(String config);

    /**
     * Reads spooled events as JSON {"epoch":n,"events":[...],"last":seq,"first":seq,"more":bool}.
     * A cursor may acknowledge events only inside the same spool epoch.
     */
    String readEvents(long epoch, long afterSeq, int max);

    /**
     * Reads the system's per-access records at or after fromTime as JSON
     * {"events":[...],"next":n,"more":bool}. Offset zero starts a fresh snapshot; a non-zero next
     * continues the same snapshot when more is true.
     */
    String readDiscreteHistory(long fromTime, int offset, int max);

    /**
     * Reads long-term access counts for configured operations as a newest-first JSON array of
     * {"from","to","ops":[{"uid","pkg","op","fg","bg","fgRejected","bgRejected","durationMs"}]},
     * covering time slots that ended after sinceTime, skipping skip entries and returning at most max.
     */
    String readHistoricalOps(long sinceTime, int skip, int max);

    /** Reports the monitor's own resource usage as JSON. */
    String footprint();

    /**
     * Returns problem-report details as JSON {"uid","pid","context","uptimeMs","log"}: SELinux
     * context, uptime, and the tail of the monitor log (collector starts, refusals, exits). No
     * recorded events are included.
     */
    String diagnostics();

    /** Stops collection, writes remaining events, and reports whether trace records were lost. */
    boolean finishRecording();

    void shutdown();

    /**
     * Changes one package for the calling user. Actions: disable, enable, suspend, unsuspend,
     * uninstall (removes app and data for this user), remove (preinstalled app for this user),
     * restore, or reinstall (from backups/<packageName>/ under the app's external files).
     * Only remove accepts resetUpdates (rollback first, requires keepData=false).
     * Returns JSON {"ok":bool,"output":text}; optional "failure" is PERMISSION_DENIED,
     * NOT_APPLIED, UNVERIFIED, RESET_ONLY, POLICY_BLOCKED or VENDOR_BLOCKED as applicable, and
     * "running" may report the observed process state after a disable or removal.
     */
    String managePackage(String action, String packageName, long backedUpVersion, boolean keepData, boolean resetUpdates);

    /** Returns installation identity, base and split APK sizes for a third-party app owned by the caller. */
    String packageApks(String packageName, int uid);

    /** Opens a read-only stream for one APK of the same installation; paths come only from package identity. */
    ParcelFileDescriptor openPackageApk(String packageName, int uid, int index, String token);

    /**
     * Lists every package for the calling user as shell sees it, including ones hidden from apps,
     * as JSON with packages, packagesComplete, and modules (when APEX could be read).
     */
    String listPackages();

    /** Returns JSON array [{"name":provider,"uid":n,"pkg":name}] from the system location dump. */
    String locationProviders();

    /**
     * Reads or changes one installed app's access. [expert] permits changes affecting more than the
     * named app and reports each in "warn". Permission changes, including denyAll and restoreAll,
     * require the exact comma-separated permission names shown to the user.
     */
    String appAccess(String packageName, int uid, String action, String permission, boolean expert);

    /** Returns the app's recorded network restrictions for the calling user as a JSON array. */
    String ownedNetworkRules();

    /**
     * Reads one package's state for the calling user after an external change, as JSON
     * {"installed":bool,"enabled":n,"suspended":bool}, optionally with "running"; {} if unreadable.
     */
    String packageState(String packageName, boolean checkRunning);

    /**
     * Lists changes made through appAccess that remain in effect, each read back, as JSON array of
     * {"pkg","uid","installedAt","permissions"?:[name],"ops"?:[op],"bucket"?:true,"battery"?:true}.
     */
    String ownedChanges();

    /**
     * Reports special access held by apps for the calling user. ops is a comma-separated list of
     * app ops. Returns JSON with ops, opsOff, batteryUser, batterySystem, accessibility, listeners,
     * fixed, and role; unreadable lists are omitted.
     */
    String capabilities(String ops);

    /**
     * Reads requested and granted permissions for comma-separated packages for the calling user,
     * limited to comma-separated [permissions], as JSON
     * {pkg:{"uid","flags","requested":[name],"granted":[name]}}; unreadable packages are omitted.
     */
    String packagePermissions(String packages, String permissions);
}