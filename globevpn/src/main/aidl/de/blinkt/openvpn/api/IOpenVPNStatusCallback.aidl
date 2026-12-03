/*
 * OpenVPN for Android remoteExample AIDL interface.
 * Apache License 2.0. Source: https://github.com/schwabe/ics-openvpn
 */
package de.blinkt.openvpn.api;
oneway interface IOpenVPNStatusCallback {
    void newStatus(String uuid, String state, String message, String level);
}