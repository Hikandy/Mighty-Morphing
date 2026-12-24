package app.mightymorphing.extension.joey;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.Base64;
import android.util.Log;
import android.util.LruCache;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Lightweight, zero-dependency Binder client for Morphe's offline PotHelper
 * (and Morphe MicroG's PoTokens service fallback).
 *
 * Always binds and unbinds via the application context so no Activity or
 * background service connection is ever retained.
 */
final class YouTubePotClient {
    private static final String TAG = "MightyYT";
    private static final long TOKEN_TTL_MS = 30L * 60_000L;
    private static final long BIND_TIMEOUT_MS = 3_000L;

    private static final int SAFE_PARCEL_OBJECT_MAGIC = 0x4F45;
    private static final int SERVICE_ID_POTOKENS = 285;
    private static final int GMS_VERSION = 240959000;

    private static final String BROKER_DESCRIPTOR = "com.google.android.gms.common.internal.IGmsServiceBroker";
    private static final String GMS_CALLBACKS_DESCRIPTOR = "com.google.android.gms.common.internal.IGmsCallbacks";
    private static final String POTOKENS_DESCRIPTOR = "com.google.android.gms.potokens.internal.IPoTokensService";
    private static final String TOKEN_CALLBACKS_DESCRIPTOR = "com.google.android.gms.potokens.internal.ITokenCallbacks";

    private static final int TX_BROKER_GET_SERVICE = IBinder.FIRST_CALL_TRANSACTION + 45;
    private static final int TX_GMS_CB_POST_INIT = IBinder.FIRST_CALL_TRANSACTION;
    private static final int TX_GMS_CB_POST_INIT_WITH_INFO = IBinder.FIRST_CALL_TRANSACTION + 2;
    private static final int TX_POTOKENS_RESPONSE_STATUS_TOKEN = IBinder.FIRST_CALL_TRANSACTION + 2;
    private static final int TX_TOKEN_CB_RESPONSE_TOKEN = IBinder.FIRST_CALL_TRANSACTION + 1;

    private static final String[][] PROVIDERS = {
            {"app.morphe.pot.helper", "app.morphe.pot.helper.potokens.service.START"},
            {"app.morphe.android.gms", "com.google.android.gms.potokens.service.START"},
            {"com.mgoogle.android.gms", "com.google.android.gms.potokens.service.START"},
    };

    private static final class CachedToken {
        final String token;
        final long expiresAtMs;

        CachedToken(String token, long expiresAtMs) {
            this.token = token;
            this.expiresAtMs = expiresAtMs;
        }
    }

    private static final LruCache<String, CachedToken> CACHE = new LruCache<>(32);

    private YouTubePotClient() {
    }

    static String mintToken(Context context, String contentBinding) {
        if (context == null || contentBinding == null || contentBinding.isEmpty()) return null;
        long now = System.currentTimeMillis();
        CachedToken cached = CACHE.get(contentBinding);
        if (cached != null && cached.expiresAtMs > now) return cached.token;

        Context app = context.getApplicationContext();
        if (app == null) app = context;
        String pkg = app.getPackageName();
        byte[] bindingBytes = contentBinding.getBytes(StandardCharsets.UTF_8);

        for (String[] provider : PROVIDERS) {
            try {
                String token = bindAndMint(app, pkg, provider[0], provider[1], bindingBytes);
                if (token != null && !token.isEmpty()) {
                    Log.i(TAG, "PoToken minted via " + provider[0] + " len=" + token.length());
                    CACHE.put(contentBinding, new CachedToken(token, now + TOKEN_TTL_MS));
                    return token;
                }
                Log.w(TAG, "PoToken provider " + provider[0] + " returned empty token");
            } catch (Throwable t) {
                Log.w(TAG, "PoToken provider " + provider[0] + " failed: " + t.getClass().getSimpleName() + " " + t.getMessage());
            }
        }
        return null;
    }

    private static String bindAndMint(
            Context app,
            String callingPkg,
            String targetPkg,
            String action,
            byte[] bindingBytes
    ) {
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<String> result = new AtomicReference<>();

        ServiceConnection conn = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder broker) {
                try {
                    requestService(broker, callingPkg, bindingBytes, result, latch);
                } catch (Throwable t) {
                    Log.w(TAG, "PoToken broker call failed: " + t.getClass().getSimpleName() + " " + t.getMessage());
                    latch.countDown();
                }
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {
                latch.countDown();
            }

            @Override
            public void onBindingDied(ComponentName name) {
                latch.countDown();
            }

            @Override
            public void onNullBinding(ComponentName name) {
                latch.countDown();
            }
        };

        Intent intent = new Intent(action).setPackage(targetPkg);
        boolean bound = false;
        try {
            bound = app.bindService(intent, conn, Context.BIND_AUTO_CREATE);
            if (!bound) return null;
            latch.await(BIND_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            return result.get();
        } catch (Throwable t) {
            Log.w(TAG, "PoToken bind failed for " + targetPkg + ": " + t.getClass().getSimpleName() + " " + t.getMessage());
            return null;
        } finally {
            if (bound) {
                try {
                    app.unbindService(conn);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static void requestService(
            IBinder broker,
            String callingPkg,
            byte[] bindingBytes,
            AtomicReference<String> result,
            CountDownLatch latch
    ) throws RemoteException {
        Binder gmsCallbacks = new Binder() {
            @Override
            protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
                if (code == INTERFACE_TRANSACTION) {
                    if (reply != null) reply.writeString(GMS_CALLBACKS_DESCRIPTOR);
                    return true;
                }
                if (code == TX_GMS_CB_POST_INIT || code == TX_GMS_CB_POST_INIT_WITH_INFO) {
                    data.enforceInterface(GMS_CALLBACKS_DESCRIPTOR);
                    int statusCode = data.readInt();
                    IBinder serviceBinder = data.readStrongBinder();
                    if (reply != null) reply.writeNoException();
                    if (statusCode == 0 && serviceBinder != null) {
                        try {
                            requestPoToken(serviceBinder, bindingBytes, result, latch);
                        } catch (Throwable t) {
                            Log.w(TAG, "PoToken service call failed: " + t.getClass().getSimpleName() + " " + t.getMessage());
                            latch.countDown();
                        }
                    } else {
                        Log.w(TAG, "PoToken broker returned status=" + statusCode + " binder=" + (serviceBinder != null));
                        latch.countDown();
                    }
                    return true;
                }
                return super.onTransact(code, data, reply, flags);
            }
        };

        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(BROKER_DESCRIPTOR);
            data.writeStrongBinder(gmsCallbacks);
            data.writeInt(1);
            writeGetServiceRequest(data, callingPkg);
            broker.transact(TX_BROKER_GET_SERVICE, data, reply, 0);
            reply.readException();
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static void requestPoToken(
            IBinder poTokensService,
            byte[] bindingBytes,
            AtomicReference<String> result,
            CountDownLatch latch
    ) throws RemoteException {
        Binder tokenCallbacks = new Binder() {
            @Override
            protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
                if (code == INTERFACE_TRANSACTION) {
                    if (reply != null) reply.writeString(TOKEN_CALLBACKS_DESCRIPTOR);
                    return true;
                }
                if (code == TX_TOKEN_CB_RESPONSE_TOKEN) {
                    data.enforceInterface(TOKEN_CALLBACKS_DESCRIPTOR);
                    try {
                        if (data.readInt() != 0) skipSafeParcelObject(data);
                        if (data.readInt() != 0) {
                            byte[] raw = readPoTokenBytes(data);
                            if (raw != null && raw.length > 0) {
                                result.set(Base64.encodeToString(raw, Base64.URL_SAFE | Base64.NO_WRAP));
                            }
                        }
                    } finally {
                        if (reply != null) reply.writeNoException();
                        latch.countDown();
                    }
                    return true;
                }
                return super.onTransact(code, data, reply, flags);
            }
        };

        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(POTOKENS_DESCRIPTOR);
            data.writeStrongBinder(tokenCallbacks);
            data.writeInt(1);
            data.writeByteArray(bindingBytes);
            poTokensService.transact(TX_POTOKENS_RESPONSE_STATUS_TOKEN, data, reply, 0);
            reply.readException();
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    /** Encodes a microG SafeParcel GetServiceRequest for PO_TOKENS (serviceId 285). */
    static void writeGetServiceRequest(Parcel parcel, String packageName) {
        int objStart = writeObjectHeader(parcel, SAFE_PARCEL_OBJECT_MAGIC);
        // Field 1: versionCode = 6
        writeHeader(parcel, 1, 4);
        parcel.writeInt(6);
        // Field 2: serviceId = 285
        writeHeader(parcel, 2, 4);
        parcel.writeInt(SERVICE_ID_POTOKENS);
        // Field 3: gmsVersion = 240959000
        writeHeader(parcel, 3, 4);
        parcel.writeInt(GMS_VERSION);
        // Field 4: packageName
        if (packageName != null) {
            int sStart = writeObjectHeader(parcel, 4);
            parcel.writeString(packageName);
            finishObjectHeader(parcel, sStart);
        }
        // Field 12: supportsConnectionInfo = true
        writeHeader(parcel, 12, 4);
        parcel.writeInt(1);
        finishObjectHeader(parcel, objStart);
    }

    /** Decodes field 1 (byte[]) from a microG SafeParcel PoToken object. */
    static byte[] readPoTokenBytes(Parcel parcel) {
        int end = readObjectHeader(parcel);
        byte[] token = null;
        while (parcel.dataPosition() < end) {
            int header = parcel.readInt();
            int fieldId = header & 0xFFFF;
            int size = readSize(parcel, header);
            if (size < 0 || parcel.dataPosition() + size > end) break;
            if (fieldId == 1) {
                if (size == 0) {
                    token = null;
                } else {
                    int start = parcel.dataPosition();
                    token = parcel.createByteArray();
                    parcel.setDataPosition(start + size);
                }
            } else {
                parcel.setDataPosition(parcel.dataPosition() + size);
            }
        }
        parcel.setDataPosition(end);
        return token;
    }

    private static void skipSafeParcelObject(Parcel parcel) {
        int end = readObjectHeader(parcel);
        parcel.setDataPosition(end);
    }

    private static void writeHeader(Parcel parcel, int fieldId, int size) {
        if (size >= 0xFFFF) {
            parcel.writeInt(0xFFFF0000 | fieldId);
            parcel.writeInt(size);
        } else {
            parcel.writeInt((size << 16) | fieldId);
        }
    }

    private static int writeObjectHeader(Parcel parcel, int fieldId) {
        writeHeader(parcel, fieldId, 0xFFFF);
        return parcel.dataPosition();
    }

    private static void finishObjectHeader(Parcel parcel, int start) {
        int end = parcel.dataPosition();
        int length = end - start;
        parcel.setDataPosition(start - 4);
        parcel.writeInt(length);
        parcel.setDataPosition(end);
    }

    private static int readObjectHeader(Parcel parcel) {
        int header = parcel.readInt();
        int size = readSize(parcel, header);
        int start = parcel.dataPosition();
        if ((header & 0xFFFF) != SAFE_PARCEL_OBJECT_MAGIC) {
            throw new IllegalStateException("Expected SafeParcel object header, got 0x" + Integer.toHexString(header));
        }
        int end = start + size;
        if (end < start || end > parcel.dataSize()) {
            throw new IllegalStateException("Invalid SafeParcel size start=" + start + " end=" + end);
        }
        return end;
    }

    private static int readSize(Parcel parcel, int header) {
        if ((header & 0xFFFF0000) != 0xFFFF0000) {
            return (header >> 16) & 0xFFFF;
        }
        return parcel.readInt();
    }
}
