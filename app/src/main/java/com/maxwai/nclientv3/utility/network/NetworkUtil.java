package com.maxwai.nclientv3.utility.network;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.maxwai.nclientv3.utility.LogUtility;

public class NetworkUtil {
    private volatile static ConnectionType type = ConnectionType.WIFI;

    public static ConnectionType getType() {
        return type;
    }

    public static void setType(ConnectionType x) {
        LogUtility.d("new Status: " + x);
        type = x;
    }

    public static boolean isOnline(@Nullable Context context) {
        if (context == null) return true;
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getApplicationContext()
                .getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return true;
            Network active = cm.getActiveNetwork();
            if (active == null) return false;
            NetworkCapabilities caps = cm.getNetworkCapabilities(active);
            return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (SecurityException e) {
            LogUtility.w("Unable to inspect connectivity state", e);
            return true;
        }
    }

    private static ConnectionType getConnectivityPostLollipop(ConnectivityManager cm, Network network) {
        NetworkCapabilities capabilities = cm.getNetworkCapabilities(network);
        if (capabilities == null) {
            return ConnectionType.WIFI;
        }
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR))
            return ConnectionType.CELLULAR;
        return ConnectionType.WIFI;
    }

    public static void initConnectivity(@NonNull Context context) {
        context = context.getApplicationContext();
        ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        assert cm != null;

        NetworkRequest.Builder builder = new NetworkRequest.Builder();
        builder.addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        builder.addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR);
        builder.addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET);
        builder.addTransportType(NetworkCapabilities.TRANSPORT_WIFI);

        ConnectivityManager.NetworkCallback callback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(@NonNull Network network) {
                super.onAvailable(network);
                setType(getConnectivityPostLollipop(cm, network));
            }
        };
        try {
            cm.registerNetworkCallback(builder.build(), callback);
            Network[] networks = cm.getAllNetworks();
            if (networks.length > 0)
                setType(getConnectivityPostLollipop(cm, networks[0]));
        } catch (SecurityException e) {
            LogUtility.e("Problem initializing connectivity", e);
        }
    }

    public enum ConnectionType {WIFI, CELLULAR}

}
