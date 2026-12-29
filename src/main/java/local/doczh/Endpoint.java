package local.doczh;

import com.google.gson.*;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;

/** 单次翻译的不可变配置。密钥仅用于对应的 Chat Completions 地址。 */
final class Endpoint {
    private static final HttpClient HTTP = HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(10)).build();
    private final URI url;
    private final String model;
    private final String key;

    Endpoint(String base,String model,String key) {
        url = address(base);
        this.model = model.strip();
        this.key = key == null ? "" : key.strip();
        if (this.model.isEmpty()) throw new IllegalArgumentException("请填写模型 ID");
        if (!this.key.matches("[!-~]*")) throw new IllegalArgumentException("请只填写 API Key，不含 Bearer 前缀或空格");
    }

    static URI address(String base) {
        if (base.isBlank()) throw new IllegalArgumentException("请先在设置 → 工具 → 注译 配置接口和模型");
        URI uri;
        try { uri = URI.create(base.strip().replaceFirst("/+$","")); }
        catch (IllegalArgumentException ex) { throw new IllegalArgumentException("接口地址格式错误"); }
        String host = uri.getHost();
        if (host==null || uri.getUserInfo()!=null || uri.getRawQuery()!=null || uri.getFragment()!=null || uri.getPort()>65535)
            throw new IllegalArgumentException("请填写不含凭据、查询参数或片段的接口地址");
        if (!"https".equalsIgnoreCase(uri.getScheme()) && !("http".equalsIgnoreCase(uri.getScheme())
            && Set.of("localhost","127.0.0.1","[::1]").contains(host)))
            throw new IllegalArgumentException("外部接口请使用 HTTPS，仅本机允许 HTTP");
        String path = uri.getPath();
        if (path.endsWith("/chat/completions")) return uri;
        return URI.create(uri + (path.isEmpty() ? "/v1" : "") + "/chat/completions");
    }

    String chat(String instruction,String input) throws Exception {
        String body = new Gson().toJson(Map.of("model",model,"stream",false,
            "messages",List.of(Map.of("role","system","content",instruction),Map.of("role","user","content",input))));
        var builder = HttpRequest.newBuilder(url).timeout(Duration.ofSeconds(90))
            .header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(body));
        if (!key.isEmpty()) builder.header("Authorization","Bearer "+key);
        var response = HTTP.send(builder.build(),HttpResponse.BodyHandlers.ofString(java.nio.charset.StandardCharsets.UTF_8));
        int code = response.statusCode();
        // 网关错误可能回显请求内容，用户提示只含状态码及处理建议。
        if (code!=200) throw new IllegalArgumentException("HTTP "+code+"，"+switch(code) {
            case 401,403 -> "请检查 API Key 和模型权限";
            case 404 -> "请检查接口路径和模型名";
            case 429 -> "请求过于频繁或额度不足";
            default -> "请检查 Chat Completions 配置和服务状态";
        });
        try {
            var choice = JsonParser.parseString(response.body()).getAsJsonObject()
                .getAsJsonArray("choices").get(0).getAsJsonObject();
            var finish = choice.get("finish_reason");
            if (finish!=null && !finish.isJsonNull() && !"stop".equals(finish.getAsString()))
                throw new IllegalStateException();
            String text = choice.getAsJsonObject("message").get("content").getAsString().strip();
            if (!text.isBlank()) return text;
        } catch (RuntimeException ignored) { /* 不显示可能包含敏感信息的原始响应。 */ }
        throw new IllegalArgumentException("返回为空、被截断或不符合 Chat Completions 格式");
    }
}
