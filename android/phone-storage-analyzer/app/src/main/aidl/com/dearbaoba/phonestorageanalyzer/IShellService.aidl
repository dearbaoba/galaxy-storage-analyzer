package com.dearbaoba.phonestorageanalyzer;

interface IShellService {
    void destroy() = 16777114;
    long measure(String path) = 1;
    String appopsGet(String packageName) = 2;
    String appopsSet(String packageName, String op, String mode) = 3;
    int shellUid() = 4;
    String trimCaches() = 5;
    String packageCommand(String action, String packageName) = 6;
    String runtimePerm(String action, String packageName, String permission) = 7;
    String clearAppCache(String packageName) = 8;
    String measureExternal() = 9;
    String appopsQuery(String op) = 10;
}
