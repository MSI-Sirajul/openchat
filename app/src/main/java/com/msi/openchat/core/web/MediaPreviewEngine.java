package com.msi.openchat.core.web;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.net.URI;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Classifies public HTTPS URLs into unified media/web preview types
 * (YouTube, direct Video, direct Audio, direct Image, or Website/Web App).
 */
public final class MediaPreviewEngine {

    public enum MediaKind {
        WEBSITE,
        YOUTUBE,
        VIDEO,
        AUDIO,
        IMAGE
    }

    public static final class MediaDescriptor {
        @NonNull public final MediaKind kind;
        @NonNull public final String url;
        @NonNull public final String domain;
        @Nullable public final String youtubeId;
        @Nullable public final String suggestedThumbnailUrl;

        public MediaDescriptor(
                @NonNull MediaKind kind,
                @NonNull String url,
                @NonNull String domain,
                @Nullable String youtubeId,
                @Nullable String suggestedThumbnailUrl
        ) {
            this.kind = kind;
            this.url = url;
            this.domain = domain;
            this.youtubeId = youtubeId;
            this.suggestedThumbnailUrl = suggestedThumbnailUrl;
        }
    }

    private static final Pattern YOUTUBE_ID_PATTERN = Pattern.compile(
            "(?:youtube\\.com/(?:watch\\?(?:.*&)?v=|embed/|shorts/|live/)|youtu\\.be/|youtube-nocookie\\.com/embed/)([A-Za-z0-9_-]{11})",
            Pattern.CASE_INSENSITIVE
    );

    private MediaPreviewEngine() {}

    @Nullable
    public static MediaDescriptor classify(@Nullable String rawUrl) {
        if (!WebSecurityManager.isSafePublicHttpUrl(rawUrl)) return null;
        String url = rawUrl.trim();
        String domain = WebSecurityManager.extractHost(url);

        String ytId = extractYoutubeId(url);
        if (ytId != null) {
            return new MediaDescriptor(
                    MediaKind.YOUTUBE,
                    url,
                    domain.isEmpty() ? "youtube.com" : domain,
                    ytId,
                    "https://i.ytimg.com/vi/" + ytId + "/hqdefault.jpg"
            );
        }

        String path = extractLowerPath(url);
        if (hasAnyExtension(path, ".png", ".jpg", ".jpeg", ".webp", ".gif", ".avif")) {
            return new MediaDescriptor(MediaKind.IMAGE, url, domain, null, url);
        }
        if (hasAnyExtension(path, ".mp4", ".webm", ".mkv", ".mov", ".m3u8")) {
            return new MediaDescriptor(MediaKind.VIDEO, url, domain, null, null);
        }
        if (hasAnyExtension(path, ".mp3", ".m4a", ".aac", ".ogg", ".wav", ".flac", ".opus")) {
            return new MediaDescriptor(MediaKind.AUDIO, url, domain, null, null);
        }
        return new MediaDescriptor(MediaKind.WEBSITE, url, domain, null, null);
    }

    @Nullable
    public static String extractYoutubeId(@Nullable String rawUrl) {
        if (rawUrl == null || rawUrl.trim().isEmpty()) return null;
        Matcher m = YOUTUBE_ID_PATTERN.matcher(rawUrl.trim());
        return m.find() ? m.group(1) : null;
    }

    @NonNull
    private static String extractLowerPath(@NonNull String url) {
        try {
            String path = URI.create(url).getPath();
            return path == null ? "" : path.toLowerCase(Locale.US);
        } catch (Exception ignored) {
            return url.toLowerCase(Locale.US);
        }
    }

    private static boolean hasAnyExtension(@NonNull String lowerPath, String... exts) {
        for (String ext : exts) {
            if (lowerPath.endsWith(ext)) return true;
        }
        return false;
    }
}
