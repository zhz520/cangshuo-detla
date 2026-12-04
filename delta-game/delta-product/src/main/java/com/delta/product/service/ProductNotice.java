package com.delta.product.service;

import com.delta.common.exception.BusinessException;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.jsoup.safety.Cleaner;
import org.jsoup.safety.Safelist;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;
import java.util.StringJoiner;
import java.util.regex.Pattern;

/** Canonical safe HTML fragment, shared by the admin save, public response and checkout revision. */
public final class ProductNotice {
    private static final int MAX_LENGTH = 32_000;
    private static final Cleaner CLEANER = new Cleaner(new Safelist()
            .addTags("p", "div", "br", "strong", "b", "em", "i", "u", "s", "strike",
                    "h1", "h2", "h3", "h4", "h5", "h6", "ul", "ol", "li", "blockquote", "span", "a", "img")
            .addAttributes(":all", "style").addAttributes("a", "href", "title")
            .addAttributes("img", "src", "alt", "title")
            .addEnforcedAttribute("a", "rel", "nofollow noopener noreferrer")
            .addEnforcedAttribute("img", "referrerpolicy", "no-referrer"));
    private static final Pattern HEX_COLOR = Pattern.compile("#(?:[a-f0-9]{3}|[a-f0-9]{6})");
    private static final Pattern RGB_COLOR = Pattern.compile("rgb[(] *(\\d{1,3}) *, *(\\d{1,3}) *, *(\\d{1,3}) *[)]");
    private static final Set<String> ALIGN = Set.of("left", "right", "center", "justify", "start", "end");
    private static final Set<String> COLORS = Set.of("black", "white", "gray", "red", "green", "blue",
            "yellow", "orange", "purple", "transparent", "currentcolor");

    private ProductNotice() {}

    public static String sanitize(String html) {
        if (html == null || html.isBlank()) return null;
        if (html.length() > MAX_LENGTH) throw new BusinessException(400, "下单前弹窗提示内容过长");
        var dirty = Jsoup.parseBodyFragment(html);
        // Reject foreign-namespace and raw-text subtrees instead of unwrapping their descendants.
        dirty.select("svg, math, script, style, iframe, object, embed, template, noscript, textarea").remove();
        var clean = CLEANER.clean(dirty);
        clean.outputSettings().prettyPrint(false);
        Element body = clean.body();
        body.select("[style]").forEach(node -> {
            String style = safeStyle(node.attr("style"));
            if (style.isEmpty()) node.removeAttr("style");
            else node.attr("style", style);
        });
        body.select("a[href]").forEach(node -> {
            if (!safeUrl(node.attr("href"), false)) node.removeAttr("href");
        });
        body.select("img").forEach(node -> {
            if (!safeUrl(node.attr("src"), true)) node.remove();
        });
        String visibleText = body.text().codePoints()
                .filter(cp -> !Character.isWhitespace(cp) && !Character.isSpaceChar(cp) && Character.getType(cp) != Character.FORMAT)
                .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();
        if (visibleText.isEmpty() && body.select("img").isEmpty()) return null;
        String output = body.html().strip();
        if (output.length() > MAX_LENGTH) throw new BusinessException(400, "下单前弹窗提示内容过长");
        return output;
    }

    private static boolean safeUrl(String text, boolean image) {
        if (text.isEmpty() || text.length() > 2048 || text.indexOf('\\') >= 0
                || text.codePoints().anyMatch(cp -> Character.isISOControl(cp) || Character.isWhitespace(cp))) return false;
        try {
            URI uri = URI.create(text);
            if (uri.isAbsolute()) {
                return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null;
            }
            if (!text.startsWith("/") || text.startsWith("//") || uri.getRawAuthority() != null) return false;
            String path = uri.getPath();
            return path != null && path.startsWith("/") && !path.startsWith("//") && !path.contains("\\")
                    && (!image || (path.startsWith("/file/") && !path.contains("%")
                    && !java.util.Arrays.asList(path.split("/")).contains("..")));
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    private static String safeStyle(String input) {
        StringJoiner clean = new StringJoiner("; ");
        for (String item : input.split(";")) {
            int separator = item.indexOf(':');
            if (separator < 0) continue;
            String key = item.substring(0, separator).strip().toLowerCase(Locale.ROOT);
            String value = item.substring(separator + 1).strip().toLowerCase(Locale.ROOT);
            if (("text-align".equals(key) && ALIGN.contains(value))
                    || (("color".equals(key) || "background-color".equals(key)) && safeColor(value))) {
                clean.add(key + ": " + value);
            }
        }
        return clean.toString();
    }

    private static boolean safeColor(String value) {
        if (COLORS.contains(value) || HEX_COLOR.matcher(value).matches()) return true;
        var rgb = RGB_COLOR.matcher(value);
        return rgb.matches() && Integer.parseInt(rgb.group(1)) <= 255
                && Integer.parseInt(rgb.group(2)) <= 255 && Integer.parseInt(rgb.group(3)) <= 255;
    }

    public static String revision(Long productId, String safeHtml) {
        if (safeHtml == null) return null;
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest((productId + "\n" + safeHtml).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 校验用户确认的是当前商品清洗后的提示版本；提示变更后必须重新确认。 */
    public static String requireAcknowledged(Long productId, String html, String suppliedRevision) {
        String revision = revision(productId, sanitize(html));
        if (revision != null && !revision.equals(suppliedRevision))
            throw new BusinessException(409, "请阅读并确认最新的下单前提示后继续");
        return revision;
    }
}
