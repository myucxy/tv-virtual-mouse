package io.github.livingroomcontrols;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.util.Arrays;
import java.util.Base64;

final class LocalAdb {
    private static final String STORAGE = "AndroidKeyStore";
    private static final String ALIAS = "living-room-controls-adb";
    private static final int MAX_PACKET = 1024 * 1024;
    private static final int MAX_OUTPUT = 256 * 1024;
    private static final int AUTH_TOKEN = 1;
    private static final int AUTH_SIGNATURE = 2;
    private static final int AUTH_PUBLIC_KEY = 3;
    private static final byte[] RSA_SHA1_HEADER = {0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e,
            0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14};

    static String shell(int port, String command, boolean requestAuthorization) throws IOException, GeneralSecurityException {
        if (port < 1 || port > 65535) throw new IllegalArgumentException("ADB 端口无效");
        if (command.length() > 8192 || command.indexOf('\0') >= 0) throw new IllegalArgumentException("ADB 命令无效");
        KeyStore.Entry entry = openKey();
        KeyStore.PrivateKeyEntry key = (KeyStore.PrivateKeyEntry) entry;
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 2500);
            socket.setSoTimeout(requestAuthorization ? 45000 : 5000);
            DataInputStream input = new DataInputStream(socket.getInputStream());
            OutputStream output = socket.getOutputStream();
            send(output, "CNXN", 0x01000000, 4096, bytes("host::\0"));
            int attempts = 0;
            Packet packet;
            while ((packet = receive(input)).command().equals("AUTH")) {
                if (packet.arg0() != AUTH_TOKEN || packet.body().length != 20) throw new IOException("ADB 挑战无效");
                if (attempts == 0) send(output, "AUTH", AUTH_SIGNATURE, 0, sign(key.getPrivateKey(), packet.body()));
                else if (attempts == 1 && requestAuthorization) {
                    send(output, "AUTH", AUTH_PUBLIC_KEY, 0, publicKey((RSAPublicKey) key.getCertificate().getPublicKey()));
                } else throw new IOException("本机 ADB 未授权，请在设置里配对");
                attempts++;
            }
            if (!packet.command().equals("CNXN")) throw new IOException("本机 ADB 未建立连接");
            send(output, "OPEN", 1, 0, bytes("shell:" + command + '\0'));
            ByteArrayOutputStream result = new ByteArrayOutputStream();
            boolean opened = false;
            long expires = System.nanoTime() + 12000000000L;
            socket.setSoTimeout(5000);
            for (;;) {
                if (System.nanoTime() > expires) throw new IOException("ADB 命令超时");
                packet = receive(input);
                switch (packet.command()) {
                    case "OKAY" -> opened = true;
                    case "WRTE" -> {
                        if (result.size() + packet.body().length > MAX_OUTPUT) throw new IOException("ADB 输出过长");
                        result.write(packet.body());
                        send(output, "OKAY", 1, packet.arg0(), new byte[0]);
                    }
                    case "CLSE" -> {
                        if (!opened) throw new IOException("ADB 无法打开 shell");
                        if (packet.arg0() != 0) send(output, "CLSE", 1, packet.arg0(), new byte[0]);
                        return result.toString(StandardCharsets.UTF_8);
                    }
                    default -> throw new IOException("收到未知的 ADB 响应");
                }
            }
        }
    }

    private static synchronized KeyStore.Entry openKey() throws GeneralSecurityException, IOException {
        KeyStore keyStore = KeyStore.getInstance(STORAGE);
        keyStore.load(null);
        if (!keyStore.containsAlias(ALIAS)) {
            KeyPairGenerator generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, STORAGE);
            generator.initialize(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_VERIFY)
                    .setKeySize(2048).setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256)
                    .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1).build());
            generator.generateKeyPair();
        }
        return keyStore.getEntry(ALIAS, null);
    }

    private static byte[] sign(PrivateKey key, byte[] token) throws GeneralSecurityException {
        Signature signature = Signature.getInstance("NONEwithRSA");
        signature.initSign(key);
        signature.update(RSA_SHA1_HEADER);
        signature.update(token);
        return signature.sign();
    }

    static byte[] publicKey(RSAPublicKey key) {
        BigInteger modulus = key.getModulus();
        BigInteger base = BigInteger.ONE.shiftLeft(32);
        BigInteger rr = BigInteger.ONE.shiftLeft(4096).mod(modulus);
        int n0inv = modulus.modInverse(base).negate().mod(base).intValue();
        ByteBuffer packed = ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN);
        packed.putInt(64).putInt(n0inv);
        putReversed(packed, modulus);
        putReversed(packed, rr);
        packed.putInt(key.getPublicExponent().intValueExact());
        return bytes(Base64.getEncoder().encodeToString(packed.array()) + " living-room-controls@android-tv\0");
    }

    private static void putReversed(ByteBuffer target, BigInteger value) {
        byte[] data = value.toByteArray();
        for (int index = 0; index < 256; index++) target.put(index < data.length ? data[data.length - 1 - index] : 0);
    }

    private static void send(OutputStream stream, String command, int arg0, int arg1, byte[] body) throws IOException {
        int code = ByteBuffer.wrap(bytes(command)).order(ByteOrder.LITTLE_ENDIAN).getInt();
        ByteBuffer header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
        header.putInt(code).putInt(arg0).putInt(arg1).putInt(body.length).putInt(checksum(body)).putInt(~code);
        stream.write(header.array());
        stream.write(body);
        stream.flush();
    }

    private static Packet receive(DataInputStream input) throws IOException {
        byte[] raw = new byte[24];
        input.readFully(raw);
        ByteBuffer header = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        int code = header.getInt();
        int arg0 = header.getInt();
        int arg1 = header.getInt();
        int length = header.getInt();
        int sum = header.getInt();
        if (header.getInt() != ~code || length < 0 || length > MAX_PACKET) throw new IOException("ADB 数据包无效");
        byte[] body = new byte[length];
        input.readFully(body);
        if (sum != 0 && sum != checksum(body)) throw new IOException("ADB 数据包校验失败");
        return new Packet(new String(Arrays.copyOf(raw, 4), StandardCharsets.US_ASCII), arg0, arg1, body);
    }

    private static int checksum(byte[] body) {
        int result = 0;
        for (byte item : body) result += item & 0xff;
        return result;
    }

    private static byte[] bytes(String value) { return value.getBytes(StandardCharsets.UTF_8); }
    private record Packet(String command, int arg0, int arg1, byte[] body) {}
}
