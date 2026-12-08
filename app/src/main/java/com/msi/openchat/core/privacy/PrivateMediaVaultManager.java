package com.msi.openchat.core.privacy;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Local app-private encrypted media vault backed by internal storage
 * ({@code filesDir/openchat_private_vault/}) and {@link LocalCryptoManager} (AES-256-GCM).
 *
 * <ul>
 *     <li>Copies selected media into app-private internal storage and encrypts each blob using a
 *         random UUID filename ({@code <uuid>.enc}) with an encrypted manifest ({@code vault_index.enc}).</li>
 *     <li>Never deletes or modifies original user files in shared storage or remote Firebase nodes.</li>
 *     <li>Enforces strict canonical path confinement inside the vault root directory.</li>
 *     <li>Decrypted payloads are returned strictly in memory; never written to shared storage or temp caches.</li>
 * </ul>
 */
public final class PrivateMediaVaultManager {

    public static final String VAULT_DIR_NAME = "openchat_private_vault";
    private static final String MANIFEST_FILE_NAME = "vault_index.enc";
    private static final String AAD_MANIFEST = "openchat.vault.manifest.v1";
    private static final String AAD_ITEM_PREFIX = "openchat.vault.item.v1:";
    /** Bounded copy limit (16 MiB) to protect device memory during in-memory authenticated encryption. */
    public static final int MAX_IMPORT_BYTES = 16 * 1024 * 1024;
    private static final Object VAULT_LOCK = new Object();

    public static final class VaultItem {
        @NonNull public final String id;
        @NonNull public final String fileName;
        @NonNull public final String displayName;
        @NonNull public final String mimeType;
        public final long originalSizeBytes;
        public final long encryptedSizeBytes;
        public final long addedAtMs;

        public VaultItem(
                @NonNull String id,
                @NonNull String fileName,
                @NonNull String displayName,
                @NonNull String mimeType,
                long originalSizeBytes,
                long encryptedSizeBytes,
                long addedAtMs
        ) {
            this.id = id;
            this.fileName = fileName;
            this.displayName = displayName;
            this.mimeType = mimeType;
            this.originalSizeBytes = originalSizeBytes;
            this.encryptedSizeBytes = encryptedSizeBytes;
            this.addedAtMs = addedAtMs;
        }

        public boolean isImage() {
            return mimeType.toLowerCase(Locale.ROOT).startsWith("image/");
        }
    }

    private PrivateMediaVaultManager() {}

    @NonNull
    public static File getVaultDirectory(@NonNull Context context) throws IOException {
        File dir = new File(context.getApplicationContext().getFilesDir(), VAULT_DIR_NAME);
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("Unable to create private vault directory");
        }
        return dir;
    }

    /**
     * Resolves a single-level child file strictly inside {@code vaultDir}, throwing
     * {@link SecurityException} on any path traversal attempt.
     */
    @NonNull
    static File resolveSafeVaultFile(@NonNull File vaultDir, @NonNull String safeChildName)
            throws IOException {
        if (safeChildName.contains("/") || safeChildName.contains("\\") || safeChildName.contains("..")) {
            throw new SecurityException("Invalid vault file identifier");
        }
        String rootCanonical = vaultDir.getCanonicalPath();
        File candidate = new File(vaultDir, safeChildName);
        String candidateCanonical = candidate.getCanonicalPath();
        String prefix = rootCanonical.endsWith(File.separator) ? rootCanonical : rootCanonical + File.separator;
        if (!candidateCanonical.startsWith(prefix)) {
            throw new SecurityException("Vault path escapes private root");
        }
        return candidate;
    }

    /**
     * Copies a user-selected item from an Android Photo Picker / SAF {@link Uri} into the
     * encrypted app-private vault without deleting or altering the original source file.
     */
    @NonNull
    public static VaultItem importFromUri(
            @NonNull Context context,
            @NonNull Uri sourceUri,
            @Nullable String overrideDisplayName,
            @Nullable String overrideMimeType
    ) throws IOException, GeneralSecurityException {
        ContentResolver resolver = context.getApplicationContext().getContentResolver();
        String resolvedName = overrideDisplayName;
        if (resolvedName == null || resolvedName.trim().isEmpty()) {
            resolvedName = queryDisplayName(resolver, sourceUri);
        }
        if (resolvedName == null || resolvedName.trim().isEmpty()) {
            resolvedName = "Protected_Media_" + System.currentTimeMillis();
        }
        String resolvedMime = overrideMimeType;
        if (resolvedMime == null || resolvedMime.trim().isEmpty()) {
            resolvedMime = resolver.getType(sourceUri);
        }
        if (resolvedMime == null || resolvedMime.trim().isEmpty()) {
            resolvedMime = "application/octet-stream";
        }

        byte[] rawBytes;
        try (InputStream is = resolver.openInputStream(sourceUri)) {
            if (is == null) {
                throw new IOException("Unable to open selected media stream");
            }
            rawBytes = readBounded(is, MAX_IMPORT_BYTES);
        }
        return importBytes(context, rawBytes, resolvedName, resolvedMime);
    }

    /**
     * Encrypts {@code plainBytes} using AES-256-GCM and stores the blob inside the app-private vault.
     */
    @NonNull
    public static VaultItem importBytes(
            @NonNull Context context,
            @NonNull byte[] plainBytes,
            @NonNull String displayName,
            @NonNull String mimeType
    ) throws IOException, GeneralSecurityException {
        if (plainBytes.length == 0) {
            throw new IOException("Cannot import empty file into private vault");
        }
        if (plainBytes.length > MAX_IMPORT_BYTES) {
            throw new IOException("File exceeds 16 MB local private vault limit");
        }
        synchronized (VAULT_LOCK) {
            File vaultDir = getVaultDirectory(context);
            String id = UUID.randomUUID().toString();
            String safeFileName = id + ".enc";
            File targetFile = resolveSafeVaultFile(vaultDir, safeFileName);

            byte[] aad = (AAD_ITEM_PREFIX + id).getBytes(StandardCharsets.UTF_8);
            byte[] encrypted = LocalCryptoManager.encryptBytes(plainBytes, aad);
            writeBytesAtomic(targetFile, encrypted);

            String cleanName = sanitizeDisplayName(displayName);
            VaultItem item = new VaultItem(
                    id,
                    safeFileName,
                    cleanName,
                    mimeType,
                    plainBytes.length,
                    encrypted.length,
                    System.currentTimeMillis()
            );

            List<VaultItem> items = new ArrayList<>(readManifestLocked(vaultDir));
            items.add(0, item);
            writeManifestLocked(vaultDir, items);
            return item;
        }
    }

    @NonNull
    public static List<VaultItem> listItems(@NonNull Context context) {
        synchronized (VAULT_LOCK) {
            try {
                File dir = new File(context.getApplicationContext().getFilesDir(), VAULT_DIR_NAME);
                if (!dir.exists()) return Collections.emptyList();
                List<VaultItem> manifest = readManifestLocked(dir);
                List<VaultItem> valid = new ArrayList<>(manifest.size());
                for (VaultItem item : manifest) {
                    try {
                        File f = resolveSafeVaultFile(dir, item.fileName);
                        if (f.exists() && f.isFile()) {
                            valid.add(item);
                        }
                    } catch (SecurityException ignored) {
                    }
                }
                return Collections.unmodifiableList(valid);
            } catch (Exception e) {
                return Collections.emptyList();
            }
        }
    }

    public static int getItemCount(@NonNull Context context) {
        return listItems(context).size();
    }

    public static long getTotalVaultBytes(@NonNull Context context) {
        synchronized (VAULT_LOCK) {
            File dir = new File(context.getApplicationContext().getFilesDir(), VAULT_DIR_NAME);
            if (!dir.exists() || !dir.isDirectory()) return 0L;
            File[] children = dir.listFiles();
            if (children == null) return 0L;
            long total = 0L;
            for (File f : children) {
                if (f.isFile()) {
                    total += f.length();
                }
            }
            return total;
        }
    }

    /**
     * Decrypts a stored vault item strictly into memory after verifying its GCM authentication tag.
     */
    @NonNull
    public static byte[] readDecryptedBytes(@NonNull Context context, @NonNull String itemId)
            throws IOException, GeneralSecurityException {
        synchronized (VAULT_LOCK) {
            File vaultDir = getVaultDirectory(context);
            VaultItem target = null;
            for (VaultItem item : readManifestLocked(vaultDir)) {
                if (item.id.equals(itemId)) {
                    target = item;
                    break;
                }
            }
            if (target == null) {
                throw new IOException("Vault item not found");
            }
            File file = resolveSafeVaultFile(vaultDir, target.fileName);
            byte[] envelope = readAllBytes(file);
            byte[] aad = (AAD_ITEM_PREFIX + target.id).getBytes(StandardCharsets.UTF_8);
            return LocalCryptoManager.decryptBytes(envelope, aad);
        }
    }

    /**
     * Permanently deletes a single encrypted item from the app-private vault.
     * Original user files outside the vault are never touched.
     */
    public static boolean deleteItem(@NonNull Context context, @NonNull String itemId) {
        synchronized (VAULT_LOCK) {
            try {
                File vaultDir = new File(context.getApplicationContext().getFilesDir(), VAULT_DIR_NAME);
                if (!vaultDir.exists()) return false;
                List<VaultItem> current = readManifestLocked(vaultDir);
                List<VaultItem> remaining = new ArrayList<>(current.size());
                VaultItem removed = null;
                for (VaultItem item : current) {
                    if (item.id.equals(itemId)) {
                        removed = item;
                    } else {
                        remaining.add(item);
                    }
                }
                if (removed == null) return false;
                File blob = resolveSafeVaultFile(vaultDir, removed.fileName);
                if (blob.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    blob.delete();
                }
                writeManifestLocked(vaultDir, remaining);
                return true;
            } catch (Exception e) {
                return false;
            }
        }
    }

    /**
     * Permanently wipes every encrypted copy inside the local Private Media Vault.
     * Should only be called after an explicit destructive confirmation dialog.
     *
     * @return number of deleted files.
     */
    public static int wipeAllVaultContent(@NonNull Context context) {
        synchronized (VAULT_LOCK) {
            File vaultDir = new File(context.getApplicationContext().getFilesDir(), VAULT_DIR_NAME);
            if (!vaultDir.exists() || !vaultDir.isDirectory()) return 0;
            File[] files = vaultDir.listFiles();
            int deleted = 0;
            if (files != null) {
                for (File f : files) {
                    if (f.isFile() && f.delete()) {
                        deleted++;
                    }
                }
            }
            return deleted;
        }
    }

    @NonNull
    private static List<VaultItem> readManifestLocked(@NonNull File vaultDir) {
        try {
            File manifestFile = resolveSafeVaultFile(vaultDir, MANIFEST_FILE_NAME);
            if (!manifestFile.exists() || !manifestFile.isFile()) {
                return Collections.emptyList();
            }
            byte[] envelope = readAllBytes(manifestFile);
            String json = LocalCryptoManager.decryptUtf8(envelope, AAD_MANIFEST);
            JSONArray array = new JSONArray(json);
            List<VaultItem> out = new ArrayList<>(array.length());
            for (int i = 0; i < array.length(); i++) {
                JSONObject o = array.getJSONObject(i);
                String id = o.optString("id", "");
                String fileName = o.optString("fileName", "");
                if (id.isEmpty() || fileName.isEmpty()) continue;
                out.add(new VaultItem(
                        id,
                        fileName,
                        o.optString("displayName", "Protected Media"),
                        o.optString("mimeType", "application/octet-stream"),
                        o.optLong("originalSize", 0L),
                        o.optLong("encryptedSize", 0L),
                        o.optLong("addedAtMs", 0L)
                ));
            }
            return out;
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    private static void writeManifestLocked(@NonNull File vaultDir, @NonNull List<VaultItem> items)
            throws IOException, GeneralSecurityException {
        JSONArray array = new JSONArray();
        try {
            for (VaultItem item : items) {
                JSONObject o = new JSONObject();
                o.put("id", item.id);
                o.put("fileName", item.fileName);
                o.put("displayName", item.displayName);
                o.put("mimeType", item.mimeType);
                o.put("originalSize", item.originalSizeBytes);
                o.put("encryptedSize", item.encryptedSizeBytes);
                o.put("addedAtMs", item.addedAtMs);
                array.put(o);
            }
        } catch (Exception e) {
            throw new IOException("Failed to serialize vault manifest", e);
        }
        byte[] envelope = LocalCryptoManager.encryptUtf8(array.toString(), AAD_MANIFEST);
        File manifestFile = resolveSafeVaultFile(vaultDir, MANIFEST_FILE_NAME);
        writeBytesAtomic(manifestFile, envelope);
    }

    private static void writeBytesAtomic(@NonNull File target, @NonNull byte[] data) throws IOException {
        File tmp = new File(target.getParentFile(), target.getName() + ".tmp");
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(data);
            fos.getFD().sync();
        }
        if (target.exists() && !target.delete()) {
            // Best-effort overwrite fallback
            try (FileOutputStream fos = new FileOutputStream(target)) {
                fos.write(data);
                fos.getFD().sync();
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return;
        }
        if (!tmp.renameTo(target)) {
            try (FileOutputStream fos = new FileOutputStream(target)) {
                fos.write(data);
                fos.getFD().sync();
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    @NonNull
    private static byte[] readAllBytes(@NonNull File file) throws IOException {
        long len = file.length();
        if (len > MAX_IMPORT_BYTES + 1024L) {
            throw new IOException("Vault blob exceeds supported size");
        }
        try (FileInputStream fis = new FileInputStream(file)) {
            return readBounded(fis, MAX_IMPORT_BYTES + 1024);
        }
    }

    @NonNull
    private static byte[] readBounded(@NonNull InputStream is, int maxBytes) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buf = new byte[16 * 1024];
        int total = 0;
        int read;
        while ((read = is.read(buf)) != -1) {
            total += read;
            if (total > maxBytes) {
                throw new IOException("Selected file exceeds 16 MB private vault limit");
            }
            baos.write(buf, 0, read);
        }
        return baos.toByteArray();
    }

    @Nullable
    private static String queryDisplayName(@NonNull ContentResolver resolver, @NonNull Uri uri) {
        try (Cursor cursor = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    return cursor.getString(idx);
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    @NonNull
    private static String sanitizeDisplayName(@NonNull String raw) {
        String trimmed = raw.replace('\r', ' ').replace('\n', ' ').trim();
        int slash = Math.max(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'));
        if (slash >= 0 && slash + 1 < trimmed.length()) {
            trimmed = trimmed.substring(slash + 1);
        }
        if (trimmed.isEmpty()) return "Protected Media";
        if (trimmed.length() > 80) {
            trimmed = trimmed.substring(0, 80);
        }
        return trimmed;
    }
}
