package com.ainodes.modules.workspace.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Controlled public-web access executed inside an AI node's container. */
@Service
public class WebAccessService {
    private static final int MIN_RESPONSE_CHARS = 1_000;
    private static final int MAX_RESPONSE_CHARS = 30_000;
    private static final long MAX_IMAGE_BYTES = 10L * 1024 * 1024;

    private final ContainerService containerService;
    private final WorkspaceService workspaceService;
    private final ObjectMapper objectMapper;
    private final boolean allowSyntheticProxyAddresses;

    public WebAccessService(ContainerService containerService,
                            WorkspaceService workspaceService,
                            ObjectMapper objectMapper,
                            @Value("${web-access.allow-synthetic-proxy-addresses:false}")
                            boolean allowSyntheticProxyAddresses) {
        this.containerService = containerService;
        this.workspaceService = workspaceService;
        this.objectMapper = objectMapper;
        this.allowSyntheticProxyAddresses = allowSyntheticProxyAddresses;
    }

    public record DownloadedImage(String fileName, String mimeType, long sizeBytes, String sourceUrl) {}

    /** Search Wikimedia Commons and normalize the licensing fields needed by image workflows. */
    public String searchCommonsImages(String nodeId, String rawQuery, int requestedLimit,
                                      int requestedOffset, int timeoutSeconds) {
        String query = rawQuery == null ? "" : rawQuery.trim();
        if (query.isBlank()) throw new IllegalArgumentException("搜索关键词不能为空");
        if (query.length() > 200) throw new IllegalArgumentException("搜索关键词不能超过 200 个字符");
        int limit = Math.min(Math.max(requestedLimit, 1), 12);
        int offset = Math.min(Math.max(requestedOffset, 0), 500);
        int timeout = Math.min(Math.max(timeoutSeconds, 5), 60);

        StringBuilder url = new StringBuilder("https://commons.wikimedia.org/w/api.php")
            .append("?action=query&format=json&formatversion=2")
            .append("&generator=search&gsrnamespace=6")
            .append("&gsrlimit=").append(limit)
            .append("&gsrsearch=").append(encodeQueryValue(query))
            .append("&prop=imageinfo")
            .append("&iiprop=url%7Cmime%7Csize%7Cextmetadata")
            .append("&iiextmetadatafilter=Artist%7CLicenseShortName%7CLicenseUrl%7CCredit%7CImageDescription");
        if (offset > 0) url.append("&gsroffset=").append(offset);

        String fetched = fetch(nodeId, url.toString(), timeout, MAX_RESPONSE_CHARS);
        JsonNode response = parseFetchedJson(fetched);
        ObjectNode normalized = objectMapper.createObjectNode();
        normalized.put("source", "WIKIMEDIA_COMMONS_IMAGES");
        normalized.put("query", query);
        normalized.put("offset", offset);
        ArrayNode items = normalized.putArray("items");

        JsonNode pages = response.path("query").path("pages");
        if (pages.isArray()) {
            List<JsonNode> ordered = new ArrayList<>();
            pages.forEach(ordered::add);
            ordered.sort(Comparator.comparingInt(page -> page.path("index").asInt(Integer.MAX_VALUE)));
            for (JsonNode page : ordered) {
                JsonNode info = page.path("imageinfo").path(0);
                if (info.isMissingNode() || info.path("url").asText("").isBlank()) continue;
                JsonNode metadata = info.path("extmetadata");
                ObjectNode item = items.addObject();
                item.put("page_id", page.path("pageid").asLong());
                item.put("title", page.path("title").asText(""));
                item.put("file_page_url", info.path("descriptionurl").asText(""));
                item.put("direct_image_url", info.path("url").asText(""));
                item.put("mime_type", info.path("mime").asText(""));
                item.put("width", info.path("width").asInt(0));
                item.put("height", info.path("height").asInt(0));
                item.put("size_bytes", info.path("size").asLong(0));
                item.put("author", metadataText(metadata, "Artist"));
                item.put("license", metadataText(metadata, "LicenseShortName"));
                item.put("license_url", metadataText(metadata, "LicenseUrl"));
                item.put("credit", metadataText(metadata, "Credit"));
                item.put("description", metadataText(metadata, "ImageDescription"));
            }
        }

        int nextOffset = response.path("continue").path("gsroffset").asInt(-1);
        normalized.put("has_more", nextOffset >= 0);
        if (nextOffset >= 0) normalized.put("next_offset", nextOffset);
        normalized.put("verification_required", true);
        normalized.put("next_action",
            "逐项用 web_fetch 打开 file_page_url 复核作者和许可；仅下载许可清晰且适合任务的位图，随后调用 inspect_image，并保存素材来源清单。");
        try {
            return objectMapper.writeValueAsString(normalized);
        } catch (Exception e) {
            throw new IllegalStateException("搜索结果序列化失败: " + e.getMessage(), e);
        }
    }

    public String fetch(String nodeId, String rawUrl, int timeoutSeconds, int requestedMaxChars) {
        URI uri = validateUri(rawUrl);
        InetAddress address = resolvePublicAddress(uri.getHost());
        int port = uri.getPort() > 0 ? uri.getPort()
            : "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
        int timeout = Math.min(Math.max(timeoutSeconds, 5), 60);
        int maxChars = Math.min(Math.max(requestedMaxChars, MIN_RESPONSE_CHARS), MAX_RESPONSE_CHARS);
        String addressLiteral = address instanceof Inet6Address
            ? "[" + address.getHostAddress() + "]" : address.getHostAddress();

        List<String> command = new ArrayList<>(List.of(
            "curl",
            "--silent", "--show-error", "--compressed",
            "--request", "GET",
            "--connect-timeout", String.valueOf(Math.min(timeout, 10)),
            "--max-time", String.valueOf(timeout),
            "--max-filesize", String.valueOf(maxChars),
            "--proto", "=http,https",
            "--resolve", uri.getHost() + ":" + port + ":" + addressLiteral,
            "--header", "User-Agent: cowoker-ai-web-fetch/1.0",
            "--header", "Accept: text/html,application/json,text/plain;q=0.9,*/*;q=0.5",
            "--write-out", "\n\n[HTTP_STATUS:%{http_code}]\n[REDIRECT_URL:%{redirect_url}]\n",
            uri.toASCIIString()
        ));
        return containerService.executeArguments(nodeId, command, timeout + 2);
    }

    public DownloadedImage downloadImage(String nodeId, String rawUrl, String requestedFileName,
                                         int timeoutSeconds) {
        URI uri = validateUri(rawUrl);
        String fileName = workspaceService.normalizeArtifactName(requestedFileName);
        if (fileName.length() > 255) throw new IllegalArgumentException("图片文件名不能超过 255 个字符");
        String extension = extension(fileName);
        if (!List.of("png", "jpg", "jpeg", "webp", "gif").contains(extension)) {
            throw new IllegalArgumentException("只允许下载 PNG、JPEG、WEBP 或 GIF 位图；SVG 不是可用的真实配图");
        }

        InetAddress address = resolvePublicAddress(uri.getHost());
        int port = uri.getPort() > 0 ? uri.getPort()
            : "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
        int timeout = Math.min(Math.max(timeoutSeconds, 5), 60);
        String addressLiteral = address instanceof Inet6Address
            ? "[" + address.getHostAddress() + "]" : address.getHostAddress();
        String temporaryName = "image-download-" + UUID.randomUUID() + ".tmp";

        try {
            List<String> command = new ArrayList<>(List.of(
                "curl",
                "--silent", "--show-error", "--compressed",
                "--request", "GET",
                "--connect-timeout", String.valueOf(Math.min(timeout, 10)),
                "--max-time", String.valueOf(timeout),
                "--max-filesize", String.valueOf(MAX_IMAGE_BYTES),
                "--proto", "=http,https",
                "--resolve", uri.getHost() + ":" + port + ":" + addressLiteral,
                "--header", "User-Agent: cowoker-ai-image-fetch/1.0",
                "--header", "Accept: image/png,image/jpeg,image/webp,image/gif;q=0.9,*/*;q=0.1",
                "--output", "/workspace/" + temporaryName,
                "--write-out", "\n[HTTP_STATUS:%{http_code}]\n[CONTENT_TYPE:%{content_type}]\n"
                    + "[SIZE_DOWNLOAD:%{size_download}]\n[REDIRECT_URL:%{redirect_url}]\n",
                uri.toASCIIString()
            ));
            String result = containerService.executeArguments(nodeId, command, timeout + 2);
            int status = markerInt(result, "HTTP_STATUS", 0);
            if (status >= 300 && status < 400) {
                String redirect = marker(result, "REDIRECT_URL");
                throw new IllegalArgumentException("图片地址发生重定向，请校验后用 download_image 访问新地址: " + redirect);
            }
            if (!result.startsWith("退出码: 0") || status < 200 || status >= 300) {
                throw new IllegalArgumentException("图片下载失败，HTTP " + status + "；" + firstLine(result));
            }

            byte[] bytes = workspaceService.readArtifactBytes(nodeId, temporaryName);
            if (bytes.length == 0 || bytes.length > MAX_IMAGE_BYTES) {
                throw new IllegalArgumentException("图片为空或超过 10MB 限制");
            }
            String mimeType = detectRasterMime(bytes);
            if (mimeType == null) {
                throw new IllegalArgumentException("下载内容不是有效的 PNG、JPEG、WEBP 或 GIF 位图");
            }
            if (!extensionMatches(extension, mimeType)) {
                throw new IllegalArgumentException("文件扩展名与实际图片格式不一致：" + extension + " / " + mimeType);
            }
            String responseContentType = marker(result, "CONTENT_TYPE").toLowerCase(Locale.ROOT);
            if (!responseContentType.isBlank() && !responseContentType.startsWith("image/")
                    && !"application/octet-stream".equals(responseContentType)) {
                throw new IllegalArgumentException("远程服务器返回的 Content-Type 不是图片：" + responseContentType);
            }

            workspaceService.saveArtifactBytes(nodeId, fileName, bytes, nodeId);
            return new DownloadedImage(fileName, mimeType, bytes.length, uri.toASCIIString());
        } finally {
            workspaceService.deleteArtifact(nodeId, workspaceService.toVirtualArtifactId(temporaryName));
        }
    }

    private URI validateUri(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank() || rawUrl.length() > 2_000) {
            throw new IllegalArgumentException("url 不能为空且不能超过 2000 字符");
        }
        try {
            URI uri = URI.create(rawUrl.trim()).normalize();
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!"http".equals(scheme) && !"https".equals(scheme)) {
                throw new IllegalArgumentException("只允许 http 或 https URL");
            }
            if (uri.getHost() == null || uri.getHost().isBlank() || uri.getUserInfo() != null) {
                throw new IllegalArgumentException("URL 必须包含有效公网主机且不能包含用户凭据");
            }
            if (uri.getFragment() != null) {
                throw new IllegalArgumentException("URL 不应包含 fragment");
            }
            int port = uri.getPort();
            if (port != -1 && port != 80 && port != 443) {
                throw new IllegalArgumentException("web_fetch 只允许 80 或 443 端口");
            }
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            if (host.equals("localhost") || host.endsWith(".localhost") || host.endsWith(".local")
                    || host.endsWith(".internal") || host.endsWith(".lan") || host.endsWith(".home")) {
                throw new IllegalArgumentException("禁止访问本机或内部域名");
            }
            return uri;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("URL 格式无效: " + e.getMessage(), e);
        }
    }

    private String encodeQueryValue(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private JsonNode parseFetchedJson(String fetched) {
        int status = markerInt(fetched, "HTTP_STATUS", 0);
        if (status < 200 || status >= 300) {
            throw new IllegalArgumentException("公开检索服务返回 HTTP " + status);
        }
        int firstNewline = fetched == null ? -1 : fetched.indexOf('\n');
        int marker = fetched == null ? -1 : fetched.indexOf("\n\n[HTTP_STATUS:");
        if (firstNewline < 0 || marker <= firstNewline) {
            throw new IllegalArgumentException("公开检索服务返回了无法识别的响应");
        }
        try {
            return objectMapper.readTree(fetched.substring(firstNewline + 1, marker).trim());
        } catch (Exception e) {
            throw new IllegalArgumentException("公开检索服务返回的 JSON 无法解析: " + e.getMessage(), e);
        }
    }

    private String metadataText(JsonNode metadata, String field) {
        String value = metadata.path(field).path("value").asText("");
        if (value.isBlank()) return "";
        return value.replaceAll("(?s)<[^>]*>", " ")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replaceAll("\\s+", " ")
            .trim();
    }

    private String extension(String fileName) {
        int marker = fileName.lastIndexOf('.');
        return marker < 0 ? "" : fileName.substring(marker + 1).toLowerCase(Locale.ROOT);
    }

    private String detectRasterMime(byte[] bytes) {
        if (bytes.length >= 8
                && bytes[0] == (byte) 0x89 && bytes[1] == 0x50 && bytes[2] == 0x4e && bytes[3] == 0x47
                && bytes[4] == 0x0d && bytes[5] == 0x0a && bytes[6] == 0x1a && bytes[7] == 0x0a) {
            return "image/png";
        }
        if (bytes.length >= 3 && bytes[0] == (byte) 0xff && bytes[1] == (byte) 0xd8
                && bytes[2] == (byte) 0xff) return "image/jpeg";
        if (bytes.length >= 12
                && new String(bytes, 0, 4, StandardCharsets.US_ASCII).equals("RIFF")
                && new String(bytes, 8, 4, StandardCharsets.US_ASCII).equals("WEBP")) return "image/webp";
        if (bytes.length >= 6) {
            String signature = new String(bytes, 0, 6, StandardCharsets.US_ASCII);
            if ("GIF87a".equals(signature) || "GIF89a".equals(signature)) return "image/gif";
        }
        return null;
    }

    private boolean extensionMatches(String extension, String mimeType) {
        return switch (mimeType) {
            case "image/png" -> "png".equals(extension);
            case "image/jpeg" -> "jpg".equals(extension) || "jpeg".equals(extension);
            case "image/webp" -> "webp".equals(extension);
            case "image/gif" -> "gif".equals(extension);
            default -> false;
        };
    }

    private int markerInt(String value, String name, int fallback) {
        try { return Integer.parseInt(marker(value, name)); }
        catch (Exception ignored) { return fallback; }
    }

    private String marker(String value, String name) {
        if (value == null) return "";
        String prefix = "[" + name + ":";
        int start = value.indexOf(prefix);
        if (start < 0) return "";
        int end = value.indexOf(']', start + prefix.length());
        return end < 0 ? "" : value.substring(start + prefix.length(), end).trim();
    }

    private String firstLine(String value) {
        if (value == null || value.isBlank()) return "无错误详情";
        int newline = value.indexOf('\n');
        return newline < 0 ? value : value.substring(0, newline);
    }

    private InetAddress resolvePublicAddress(String host) {
        try {
            List<InetAddress> addresses = Arrays.asList(InetAddress.getAllByName(host));
            return addresses.stream()
                .filter(this::isAllowedRemoteAddress)
                .filter(address -> address instanceof Inet4Address)
                .findFirst()
                .or(() -> addresses.stream().filter(this::isAllowedRemoteAddress).findFirst())
                .orElseThrow(() -> new IllegalArgumentException(
                    "目标主机没有可用的公网地址；若本机代理使用 198.18.0.0/15 合成 DNS，需启用 WEB_ACCESS_ALLOW_SYNTHETIC_PROXY_ADDRESSES"));
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("目标主机 DNS 解析失败: " + e.getMessage(), e);
        }
    }

    private boolean isAllowedRemoteAddress(InetAddress address) {
        return isPublicAddress(address)
            || allowSyntheticProxyAddresses && isSyntheticProxyAddress(address);
    }

    private boolean isSyntheticProxyAddress(InetAddress address) {
        if (!(address instanceof Inet4Address) || address.getAddress().length != 4) return false;
        byte[] bytes = address.getAddress();
        return Byte.toUnsignedInt(bytes[0]) == 198
            && (Byte.toUnsignedInt(bytes[1]) == 18 || Byte.toUnsignedInt(bytes[1]) == 19);
    }

    private boolean isPublicAddress(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress()
                || address.isLinkLocalAddress() || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return false;
        }
        byte[] bytes = address.getAddress();
        if (address instanceof Inet4Address && bytes.length == 4) {
            int first = Byte.toUnsignedInt(bytes[0]);
            int second = Byte.toUnsignedInt(bytes[1]);
            if (first == 0 || first == 10 || first == 127 || first >= 224) return false;
            if (first == 100 && second >= 64 && second <= 127) return false;
            if (first == 169 && second == 254) return false;
            if (first == 172 && second >= 16 && second <= 31) return false;
            if (first == 192 && second == 168) return false;
            if (first == 192 && second == 0) return false;
            return !(first == 198 && (second == 18 || second == 19));
        }
        if (address instanceof Inet6Address && bytes.length == 16) {
            int first = Byte.toUnsignedInt(bytes[0]);
            int second = Byte.toUnsignedInt(bytes[1]);
            if ((first & 0xfe) == 0xfc || (first & 0xe0) != 0x20) return false;
            if (first == 0x20 && second == 0x02) return false;
            return !(first == 0x20 && second == 0x01
                && Byte.toUnsignedInt(bytes[2]) == 0x0d && Byte.toUnsignedInt(bytes[3]) == 0xb8);
        }
        return false;
    }
}
