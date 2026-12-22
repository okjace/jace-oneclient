package com.jace.core.web;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.math.BigInteger;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Hashtable;
import java.util.List;
import java.util.function.Consumer;
import javax.naming.directory.Attribute;
import javax.naming.directory.InitialDirContext;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

/**
 * A small Let's Encrypt (ACME, RFC 8555) client for the web panel's HTTPS certificate.
 * PebbleHost doesn't give us port 80, so it proves we own the domain with a DNS TXT record (dns-01),
 * which it adds and removes through the Vercel DNS API. Files live in plugins/JaceCore/https/.
 */
final class Acme {
    static final String PRODUCTION = "https://acme-v02.api.letsencrypt.org/directory";
    static final String STAGING = "https://acme-staging-v02.api.letsencrypt.org/directory";
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();

    private final File dir;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).followRedirects(HttpClient.Redirect.NEVER).build();
    private String nonce;

    Acme(File dir) {
        this.dir = dir;
    }

    File certFile() { return new File(dir, "cert.pem"); }
    File domainKeyFile() { return new File(dir, "domain.key"); }
    File tokenFile() { return new File(dir, "vercel-token.txt"); }

    // ---------------------------------------------------------------- the certificate we have

    /** The saved certificate (leaf first), or null. */
    List<X509Certificate> chain() {
        if (!certFile().isFile()) return null;
        try (var in = new ByteArrayInputStream(Files.readAllBytes(certFile().toPath()))) {
            Collection<? extends Certificate> all = CertificateFactory.getInstance("X.509").generateCertificates(in);
            List<X509Certificate> out = new ArrayList<>();
            for (Certificate c : all) out.add((X509Certificate) c);
            return out.isEmpty() ? null : out;
        } catch (Exception e) {
            return null;
        }
    }

    /** Days until the saved certificate runs out (negative = expired, MIN_VALUE = none or not for this domain). */
    long daysLeft(String domain) {
        List<X509Certificate> c = chain();
        if (c == null || !covers(c.get(0), domain)) return Long.MIN_VALUE;
        return Duration.between(java.time.Instant.now(), c.get(0).getNotAfter().toInstant()).toDays();
    }

    private static boolean covers(X509Certificate c, String domain) {
        try {
            if (c.getSubjectAlternativeNames() != null)
                for (List<?> san : c.getSubjectAlternativeNames()) if (domain.equalsIgnoreCase(String.valueOf(san.get(1)))) return true;
        } catch (Exception ignore) { }
        return false;
    }

    /** An SSLContext with the saved key and certificate, or null if there's no usable one. */
    SSLContext sslContext(String domain) throws Exception {
        if (daysLeft(domain) < 0) return null;
        PrivateKey key = readKey(domainKeyFile()).getPrivate();
        KeyStore ks = KeyStore.getInstance("PKCS12");
        ks.load(null, null);
        char[] pw = "jace".toCharArray();
        ks.setKeyEntry("panel", key, pw, chain().toArray(new Certificate[0]));
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, pw);
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(kmf.getKeyManagers(), null, null);
        return ctx;
    }

    // ---------------------------------------------------------------- getting a new certificate

    /**
     * Gets (or renews) the certificate for {@code domain}. Slow (a minute or more): run it off the main thread.
     * @param vercelDomain the domain as it's set up in Vercel (e.g. jace.company)
     */
    void issue(String directory, String domain, String vercelDomain, String vercelToken, String vercelTeam, Consumer<String> log) throws Exception {
        dir.mkdirs();
        KeyPair account = keyFor(new File(dir, "account.key"));
        JsonObject d = JsonParser.parseString(get(directory)).getAsJsonObject();
        nonce = null;

        // 1. Account (the same key always gets the same account back).
        JsonObject acct = new JsonObject();
        acct.addProperty("termsOfServiceAgreed", true);
        Resp r = post(d.get("newAccount").getAsString(), acct, account, null, d);
        String kid = r.location;
        if (kid == null) throw new IOException("Let's Encrypt didn't return an account: " + r.body);

        // 2. Order.
        JsonObject order = new JsonObject();
        JsonArray ids = new JsonArray();
        JsonObject id = new JsonObject();
        id.addProperty("type", "dns");
        id.addProperty("value", domain);
        ids.add(id);
        order.add("identifiers", ids);
        r = post(d.get("newOrder").getAsString(), order, account, kid, d);
        String orderUrl = r.location;
        JsonObject o = r.json();

        // 3. Prove we own the domain with a TXT record.
        for (JsonElement authUrl : o.getAsJsonArray("authorizations")) {
            JsonObject auth = post(authUrl.getAsString(), null, account, kid, d).json();
            if ("valid".equals(auth.get("status").getAsString())) continue;
            JsonObject ch = null;
            for (JsonElement c : auth.getAsJsonArray("challenges"))
                if ("dns-01".equals(c.getAsJsonObject().get("type").getAsString())) ch = c.getAsJsonObject();
            if (ch == null) throw new IOException("Let's Encrypt didn't offer a DNS challenge.");
            String keyAuth = ch.get("token").getAsString() + "." + thumbprint((ECPublicKey) account.getPublic());
            String txt = B64.encodeToString(MessageDigest.getInstance("SHA-256").digest(keyAuth.getBytes(StandardCharsets.UTF_8)));
            String recordName = "_acme-challenge" + subdomain(domain, vercelDomain);
            String fqdn = "_acme-challenge." + domain;

            log.accept("Adding the TXT record " + fqdn + " in Vercel...");
            String uid = vercelAdd(vercelDomain, vercelToken, vercelTeam, recordName, txt);
            try {
                waitForDns(fqdn, txt, log);
                post(ch.get("url").getAsString(), new JsonObject(), account, kid, d);
                JsonObject a = poll(authUrl.getAsString(), account, kid, d, "pending", "processing");
                if (!"valid".equals(a.get("status").getAsString()))
                    throw new IOException("Let's Encrypt couldn't check the TXT record: " + a);
            } finally {
                try {
                    vercelDelete(vercelDomain, vercelToken, vercelTeam, uid);   // only the record we just added
                } catch (Exception e) {
                    log.accept("Couldn't remove the temporary TXT record (remove " + fqdn + " in Vercel by hand): " + e.getMessage());
                }
            }
        }

        // 4. Send the certificate request, then download the certificate.
        KeyPair domainKey = newKey();
        JsonObject fin = new JsonObject();
        fin.addProperty("csr", B64.encodeToString(csr(domain, domainKey)));
        post(o.get("finalize").getAsString(), fin, account, kid, d);
        o = poll(orderUrl, account, kid, d, "pending", "processing", "ready");
        if (!"valid".equals(o.get("status").getAsString())) throw new IOException("The order failed: " + o);
        String pem = post(o.get("certificate").getAsString(), null, account, kid, d).body;
        if (!pem.contains("BEGIN CERTIFICATE")) throw new IOException("Didn't get a certificate back.");

        writeKey(domainKeyFile(), domainKey);
        Files.writeString(certFile().toPath(), pem);
    }

    /** "_acme-challenge" + ".mcplay" for mcplay.jace.company in the Vercel domain jace.company. */
    static String subdomain(String domain, String vercelDomain) {
        if (domain.equalsIgnoreCase(vercelDomain)) return "";
        if (!domain.toLowerCase().endsWith("." + vercelDomain.toLowerCase()))
            throw new IllegalArgumentException(domain + " isn't part of the Vercel domain " + vercelDomain);
        return "." + domain.substring(0, domain.length() - vercelDomain.length() - 1);
    }

    private JsonObject poll(String url, KeyPair account, String kid, JsonObject d, String... waitWhile) throws Exception {
        for (int i = 0; i < 60; i++) {
            JsonObject j = post(url, null, account, kid, d).json();
            String st = j.get("status").getAsString();
            if (!List.of(waitWhile).contains(st)) return j;
            Thread.sleep(3000);
        }
        throw new IOException("Let's Encrypt took too long.");
    }

    /** Waits until Vercel's own name server answers with our TXT value (then a bit longer for the other one). */
    private static void waitForDns(String fqdn, String txt, Consumer<String> log) throws InterruptedException {
        long until = System.currentTimeMillis() + 180_000;
        while (System.currentTimeMillis() < until) {
            if (txtHas("ns1.vercel-dns.com", fqdn, txt) && txtHas("ns2.vercel-dns.com", fqdn, txt)) {
                Thread.sleep(10_000);
                return;
            }
            Thread.sleep(5000);
        }
        log.accept("The TXT record didn't show up within 3 minutes; asking Let's Encrypt anyway.");
    }

    private static boolean txtHas(String server, String fqdn, String txt) {
        try {
            Hashtable<String, String> env = new Hashtable<>();
            env.put("java.naming.factory.initial", "com.sun.jndi.dns.DnsContextFactory");
            env.put("java.naming.provider.url", "dns://" + server);
            InitialDirContext ctx = new InitialDirContext(env);
            try {
                Attribute a = ctx.getAttributes(fqdn, new String[] {"TXT"}).get("TXT");
                if (a == null) return false;
                for (int i = 0; i < a.size(); i++) if (String.valueOf(a.get(i)).replace("\"", "").equals(txt)) return true;
            } finally {
                ctx.close();
            }
        } catch (Exception ignore) { }
        return false;
    }

    // ---------------------------------------------------------------- Vercel DNS

    private String vercelAdd(String domain, String token, String team, String name, String value) throws Exception {
        JsonObject b = new JsonObject();
        b.addProperty("name", name);
        b.addProperty("type", "TXT");
        b.addProperty("value", value);
        b.addProperty("ttl", 60);
        HttpResponse<String> res = http.send(vercel("/v2/domains/" + enc(domain) + "/records", token, team)
                .POST(HttpRequest.BodyPublishers.ofString(b.toString())).header("Content-Type", "application/json").build(),
                HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() / 100 != 2) throw new IOException("Vercel said " + res.statusCode() + ": " + res.body());
        JsonObject j = JsonParser.parseString(res.body()).getAsJsonObject();
        if (!j.has("uid")) throw new IOException("Vercel didn't return the new record: " + res.body());
        return j.get("uid").getAsString();
    }

    private void vercelDelete(String domain, String token, String team, String uid) throws Exception {
        HttpResponse<String> res = http.send(vercel("/v2/domains/" + enc(domain) + "/records/" + enc(uid), token, team).DELETE().build(),
                HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() / 100 != 2) throw new IOException("Vercel said " + res.statusCode() + ": " + res.body());
    }

    private static HttpRequest.Builder vercel(String path, String token, String team) {
        String q = team == null || team.isBlank() ? "" : "?teamId=" + enc(team.trim());
        return HttpRequest.newBuilder(URI.create("https://api.vercel.com" + path + q))
                .timeout(Duration.ofSeconds(30)).header("Authorization", "Bearer " + token.trim());
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    // ---------------------------------------------------------------- ACME requests (JWS, ES256)

    private record Resp(int status, String location, String body) {
        JsonObject json() { return JsonParser.parseString(body).getAsJsonObject(); }
    }

    private String get(String url) throws Exception {
        HttpResponse<String> res = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() / 100 != 2) throw new IOException("GET " + url + " -> " + res.statusCode());
        return res.body();
    }

    private String newNonce(JsonObject d) throws Exception {
        HttpResponse<Void> res = http.send(HttpRequest.newBuilder(URI.create(d.get("newNonce").getAsString()))
                .method("HEAD", HttpRequest.BodyPublishers.noBody()).timeout(Duration.ofSeconds(30)).build(), HttpResponse.BodyHandlers.discarding());
        return res.headers().firstValue("Replay-Nonce").orElseThrow(() -> new IOException("No nonce from Let's Encrypt."));
    }

    /** A signed POST. payload null = POST-as-GET. kid null = sign with the full key (new account). */
    private Resp post(String url, JsonObject payload, KeyPair key, String kid, JsonObject d) throws Exception {
        for (int attempt = 0; ; attempt++) {
            if (nonce == null) nonce = newNonce(d);
            String body = jws(url, payload, key, kid, nonce);
            HttpResponse<String> res = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30))
                    .header("Content-Type", "application/jose+json").header("Accept", "application/pem-certificate-chain, application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
            nonce = res.headers().firstValue("Replay-Nonce").orElse(null);
            if (res.statusCode() / 100 == 2) return new Resp(res.statusCode(), res.headers().firstValue("Location").orElse(null), res.body());
            if (attempt < 2 && res.body().contains("badNonce")) continue;
            throw new AcmeError(res.statusCode(), res.body());
        }
    }

    static final class AcmeError extends IOException {
        final String body;
        AcmeError(int status, String body) {
            super("Let's Encrypt said " + status + ": " + body);
            this.body = body;
        }
    }

    static String jws(String url, JsonObject payload, KeyPair key, String kid, String nonce) throws Exception {
        JsonObject prot = new JsonObject();
        prot.addProperty("alg", "ES256");
        prot.addProperty("nonce", nonce);
        prot.addProperty("url", url);
        if (kid != null) prot.addProperty("kid", kid);
        else prot.add("jwk", jwk((ECPublicKey) key.getPublic()));
        String p = B64.encodeToString(prot.toString().getBytes(StandardCharsets.UTF_8));
        String pl = payload == null ? "" : B64.encodeToString(payload.toString().getBytes(StandardCharsets.UTF_8));
        Signature s = Signature.getInstance("SHA256withECDSAinP1363Format");
        s.initSign(key.getPrivate());
        s.update((p + "." + pl).getBytes(StandardCharsets.US_ASCII));
        JsonObject out = new JsonObject();
        out.addProperty("protected", p);
        out.addProperty("payload", pl);
        out.addProperty("signature", B64.encodeToString(s.sign()));
        return out.toString();
    }

    static JsonObject jwk(ECPublicKey k) {
        JsonObject j = new JsonObject();   // this exact key order is what the thumbprint needs
        j.addProperty("crv", "P-256");
        j.addProperty("kty", "EC");
        j.addProperty("x", B64.encodeToString(fixed(k.getW().getAffineX())));
        j.addProperty("y", B64.encodeToString(fixed(k.getW().getAffineY())));
        return j;
    }

    static String thumbprint(ECPublicKey k) throws Exception {
        return B64.encodeToString(MessageDigest.getInstance("SHA-256").digest(jwk(k).toString().getBytes(StandardCharsets.UTF_8)));
    }

    private static byte[] fixed(BigInteger v) {
        byte[] b = v.toByteArray(), out = new byte[32];
        int n = Math.min(32, b.length);
        System.arraycopy(b, b.length - n, out, 32 - n, n);
        return out;
    }

    // ---------------------------------------------------------------- keys

    static KeyPair newKey() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        return g.generateKeyPair();
    }

    private static KeyPair keyFor(File f) throws Exception {
        if (f.isFile()) return readKey(f);
        KeyPair k = newKey();
        writeKey(f, k);
        return k;
    }

    /** Key files: line 1 = private key (PKCS#8), line 2 = public key (X.509), both base64. Only the server can read them. */
    static void writeKey(File f, KeyPair k) throws IOException {
        Base64.Encoder e = Base64.getEncoder();
        Files.writeString(f.toPath(), e.encodeToString(k.getPrivate().getEncoded()) + "\n" + e.encodeToString(k.getPublic().getEncoded()) + "\n");
        f.setReadable(false, false);
        f.setReadable(true, true);
    }

    static KeyPair readKey(File f) throws Exception {
        String[] l = Files.readString(f.toPath()).trim().split("\n");
        KeyFactory kf = KeyFactory.getInstance("EC");
        Base64.Decoder dec = Base64.getDecoder();
        PrivateKey priv = kf.generatePrivate(new PKCS8EncodedKeySpec(dec.decode(l[0].trim())));
        PublicKey pub = kf.generatePublic(new X509EncodedKeySpec(dec.decode(l[1].trim())));
        return new KeyPair(pub, priv);
    }

    // ---------------------------------------------------------------- certificate request (PKCS#10, DER by hand)

    static byte[] csr(String domain, KeyPair k) throws Exception {
        byte[] name = seq(set(seq(oid(2, 5, 4, 3), tlv(0x0C, domain.getBytes(StandardCharsets.UTF_8)))));
        byte[] san = seq(tlv(0x82, domain.getBytes(StandardCharsets.US_ASCII)));
        byte[] ext = seq(seq(oid(2, 5, 29, 17), tlv(0x04, san)));
        byte[] attrs = tlv(0xA0, seq(oid(1, 2, 840, 113549, 1, 9, 14), set(ext)));
        byte[] info = seq(tlv(0x02, new byte[] {0}), name, k.getPublic().getEncoded(), attrs);
        Signature s = Signature.getInstance("SHA256withECDSA");
        s.initSign(k.getPrivate());
        s.update(info);
        byte[] sig = s.sign();
        byte[] bits = new byte[sig.length + 1];
        System.arraycopy(sig, 0, bits, 1, sig.length);
        return seq(info, seq(oid(1, 2, 840, 10045, 4, 3, 2)), tlv(0x03, bits));
    }

    private static byte[] seq(byte[]... parts) { return tlv(0x30, cat(parts)); }
    private static byte[] set(byte[]... parts) { return tlv(0x31, cat(parts)); }

    private static byte[] cat(byte[]... parts) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] p : parts) o.writeBytes(p);
        return o.toByteArray();
    }

    private static byte[] tlv(int tag, byte[] v) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(tag);
        int n = v.length;
        if (n < 128) o.write(n);
        else if (n < 256) { o.write(0x81); o.write(n); }
        else { o.write(0x82); o.write(n >> 8); o.write(n & 0xFF); }
        o.writeBytes(v);
        return o.toByteArray();
    }

    private static byte[] oid(long... parts) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write((int) (parts[0] * 40 + parts[1]));
        for (int i = 2; i < parts.length; i++) {
            long v = parts[i];
            int shift = 63 - Long.numberOfLeadingZeros(Math.max(v, 1)) ;
            int groups = shift / 7;
            for (int g = groups; g >= 0; g--) {
                int b = (int) ((v >> (7 * g)) & 0x7F);
                o.write(g > 0 ? b | 0x80 : b);
            }
        }
        return tlv(0x06, o.toByteArray());
    }
}
