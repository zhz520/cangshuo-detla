package com.delta.common.file.service;

import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.util.MimeTypeUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/** Quality is taken from the most specific matching range, not the largest matching q. */
final class ThumbnailAccept {
    enum Format {
        JPEG("jpg", MediaType.IMAGE_JPEG), PNG("png", MediaType.IMAGE_PNG),
        WEBP("webp", new MediaType("image", "webp")), GIF("gif", MediaType.IMAGE_GIF);

        final String extension;
        final MediaType type;

        Format(String extension, MediaType type) {
            this.extension = extension;
            this.type = type;
        }
    }

    private record Match(Format format, int specificity, double quality) {}

    static List<Format> inPreferenceOrder(List<String> headers) {
        List<MediaType> ranges = new ArrayList<>();
        if (headers == null || headers.isEmpty()) ranges.add(MediaType.ALL);
        else for (String header : headers) {
            for (String token : MimeTypeUtils.tokenize(header)) {
                if (token.isBlank()) continue;
                try {
                    MediaType range = MediaType.parseMediaType(token);
                    // We serve unparameterized image types, never an arbitrary profile.
                    if (range.getParameters().keySet().stream().allMatch(key -> key.equalsIgnoreCase("q")))
                        ranges.add(range);
                } catch (InvalidMediaTypeException invalid) {
                    // An invalid range is not permission to send any type. Keep valid siblings.
                }
            }
        }
        return Arrays.stream(Format.values()).map(format -> match(ranges, format))
                .filter(m -> m.quality > 0)
                .sorted(Comparator.comparingDouble(Match::quality).reversed()
                        .thenComparing(Comparator.comparingInt(Match::specificity).reversed())
                        // Explicit WebP wins ties; a wildcard or absent header keeps legacy defaults.
                        .thenComparingInt(m -> m.format == Format.WEBP && m.specificity == 2 ? -1 : m.format.ordinal()))
                .map(Match::format).toList();
    }

    private static Match match(List<MediaType> ranges, Format format) {
        int specificity = -1;
        double quality = 0;
        for (MediaType range : ranges) {
            if (!range.includes(format.type)) continue;
            int rank = range.isWildcardType() ? 0 : range.isWildcardSubtype() ? 1 : 2;
            if (rank > specificity) {
                specificity = rank;
                quality = range.getQualityValue();
            } else if (rank == specificity) {
                quality = Math.max(quality, range.getQualityValue());
            }
        }
        return new Match(format, specificity, quality);
    }
}
