package ca.psiphon;

public final class Tun2SocksJniLoader {
    static { System.loadLibrary("tun2socks"); }
    private Tun2SocksJniLoader() {}
    public static void initializeLogger(String className, String methodName) {
        initTun2socksLogger(className.replace('.', '/'), methodName);
    }
    private static native void initTun2socksLogger(String className, String logMethodName);
    public static native void runTun2Socks(
        int vpnInterfaceFileDescriptor,
        int vpnInterfaceMTU,
        String vpnIpv4Address,
        String vpnIpv4NetMask,
        String vpnIpv6Address,
        String socksServerAddress,
        String udpgwServerAddress,
        int udpgwTransparentDNS);
    public static native void terminateTun2Socks();
}
