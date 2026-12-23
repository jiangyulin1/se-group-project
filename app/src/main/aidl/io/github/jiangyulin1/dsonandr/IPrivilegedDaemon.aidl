package io.github.jiangyulin1.dsonandr;

/**
 * Shizuku 常驻守护进程 (daemon = true) 跨进程接口契约，由底层系统工程师 (Wa1Wai) 实现具体 UserService。
 */
interface IPrivilegedDaemon {
    String probeIdentity();
    String resolvePathJson(String path);
    String inspectPathJson(String path, boolean includeContent, boolean recursive);
    String execCommandJson(String command, long timeoutMs, int maxOutputBytes);
    String listDirectoryJson(String path, int maxEntries, boolean sortBySize);
    String dumpUiTreeJson(boolean includeBase64Preview);
    boolean injectTap(int x, int y);
    boolean injectSwipe(int x1, int y1, int x2, int y2, int durationMs);
    boolean injectKeyEvent(int keyCode);
    boolean injectTextViaClipboard(String text);
    String installApkJson(String apkPath, boolean grantRuntimePerms);
    String writeFileWithBackupJson(String targetPath, String newContentUtf8, String backupPath);
    String writeFileWithBackupCheckedJson(String targetPath, String newContentUtf8, String backupPath, String expectedRevision);
    void abortActiveOperations();
}
