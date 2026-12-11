package com.extrotsync.app;

interface IShellService {
    void destroy() = 16777114;
    void exit() = 1;
    String runCommand(String command) = 2;
    boolean writeScript(String path, String content) = 3;
}
