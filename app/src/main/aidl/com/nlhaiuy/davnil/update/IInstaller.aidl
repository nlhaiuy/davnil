package com.nlhaiuy.davnil.update;

interface IInstaller {
    // Shizuku 约定的销毁事务号
    void destroy() = 16777114;

    String install(in ParcelFileDescriptor apk, long size, boolean relaunch) = 1;
}
