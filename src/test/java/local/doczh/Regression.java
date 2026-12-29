package local.doczh;

import com.google.gson.Gson;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import static java.nio.charset.StandardCharsets.UTF_8;

/** 用回环服务核对实际请求、注释还原和失败处理，全程不访问模型提供商。 */
public final class Regression {
    private static final Gson JSON = new Gson();

    public static void main(String[] args) throws Exception {
        String target = "https://example.org/v1/chat/completions";
        for (String base : List.of("https://example.org", "https://example.org/v1/", target)) {
            assert Endpoint.address(base).toString().equals(target);
        }
        for (String base : List.of("http://example.org", "https://example.org?query=1", "https://user@example.org")) {
            try {
                Endpoint.address(base);
                throw new AssertionError("Unsafe address accepted");
            } catch (IllegalArgumentException expected) { /* 本地校验拦截 */ }
        }
        var calls = new AtomicInteger();
        var sent = new AtomicReference<String>();
        var reply = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/gateway/v1/chat/completions", exchange -> {
            calls.incrementAndGet();
            var body = JsonParser.parseString(new String(exchange.getRequestBody().readAllBytes(), UTF_8)).getAsJsonObject();
            assert body.get("model").getAsString().equals("test");
            assert !body.get("stream").getAsBoolean();
            sent.set(body.getAsJsonArray("messages").get(1).getAsJsonObject().get("content").getAsString());
            boolean authorized = "Bearer fixture".equals(exchange.getRequestHeaders().getFirst("Authorization"));
            var answer = Map.of("choices", List.of(Map.of("message", Map.of("content", reply.get()), "finish_reason", "stop")));
            byte[] data = (authorized ? JSON.toJson(answer) : "private error body").getBytes(UTF_8);
            exchange.sendResponseHeaders(authorized ? 200 : 401, data.length);
            exchange.getResponseBody().write(data);
            exchange.close();
        });
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort() + "/gateway/v1";
            var translator = new Translator(new Endpoint(base, "test", "fixture"));
            reply.set("返回记录数量。");
            assert translator.translate("/** Returns the record count. */").equals(List.of("返回记录数量。"));
            String sample = """
                /**
                 * Build a {@link Report} from the <strong>latest
                 * available</strong> revision.
                 * <p><strong>Warning:</strong> Do NOT remove <code>revisionId</code>.
                 * <img src="local.svg">
                 * <pre>
                 * hidden example
                 * </pre>
                 * @param <T> the record type
                 * @return a {@link Report} instance
                 */""";
            reply.set(JSON.toJson(List.of("用最新版本构建 Report。", "警告：不得移除 revisionId。", "记录类型", "Report 实例")));
            var lines = translator.translate(sample);
            var inputs = JSON.fromJson(sent.get(), String[].class);
            assert inputs.length == 4 && inputs[0].contains("latest available") && inputs[1].contains("NOT remove");
            assert !sent.get().contains("hidden") && !sent.get().contains("local.svg");
            assert lines.contains("用最新版本构建 Report。") && lines.contains("警告：不得移除 revisionId。");
            assert lines.contains("@param <T> 记录类型") && lines.contains("@return Report 实例");
            assert calls.get() == 2;
            expectOriginal(translator, "/** 已有中文。 */");
            assert calls.get() == 2;
            reply.set("返回一个对象。");
            expectOriginal(translator, "/** Returns a {@link Report}. */");
            reply.set("[]");
            expectOriginal(translator, sample);
            try {
                new Endpoint(base, "test", "").chat("test", "test");
                throw new AssertionError("Unauthenticated request succeeded");
            } catch (IllegalArgumentException expected) {
                assert expected.getMessage().contains("401") && !expected.getMessage().contains("private");
            }
            System.out.println("Passed: endpoint, authentication, grouping, markup, protected code and fallbacks");
        } finally {
            server.stop(0);
        }
    }

    private static void expectOriginal(Translator translator, String source) throws Exception {
        try {
            translator.translate(source);
            throw new AssertionError("Expected original documentation");
        } catch (Translator.Skipped expected) { /* 不生成无效折叠 */ }
    }
}
