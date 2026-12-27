package vn.kma.desktop;

import com.fasterxml.jackson.databind.*;
import com.sun.net.httpserver.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import vn.kma.desktop.card.*;

/** Loopback web host and fixed upstream proxy. Card operations require the authorized local Agent. */
public final class WebApplication {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();
    private static URI backend;
    private static Path web;
    private static int webPort;
    public static void main(String[] args) throws Exception {
        String base = System.getenv().getOrDefault("IDP_API_BASE_URL", "http://127.0.0.1:8080").replaceAll("/$", "");
        backend = URI.create(base);
        if (backend.getHost() == null || backend.getUserInfo() != null || backend.getQuery() != null || backend.getFragment() != null || !("https".equals(backend.getScheme()) || ("http".equals(backend.getScheme()) && Set.of("localhost", "127.0.0.1", "backend").contains(backend.getHost())))) throw new IllegalArgumentException("Invalid IDP_API_BASE_URL");
        web = Path.of("dist").toAbsolutePath().normalize();
        var bindAddress = System.getenv().getOrDefault("WEB_BIND_ADDRESS", "127.0.0.1");
        webPort=Integer.parseInt(System.getenv().getOrDefault("WEB_PORT","8787"));
        if(webPort<1||webPort>65535)throw new IllegalArgumentException("Invalid WEB_PORT");
        var server = HttpServer.create(new InetSocketAddress(bindAddress, webPort), 32);
        server.createContext("/", WebApplication::handle);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        Runtime.getRuntime().addShutdownHook(new Thread(() -> server.stop(1)));
        server.start();
        System.out.println("KMA Identity web: http://127.0.0.1:8787 | development: http://127.0.0.1:5173");
    }
    private static void handle(HttpExchange x) throws java.io.IOException {
        try {
            String host = x.getRequestHeaders().getFirst("Host");
            String origin = x.getRequestHeaders().getFirst("Origin");
            Set<String> allowedHosts = new java.util.HashSet<>(Set.of("127.0.0.1:8787", "localhost:8787", "127.0.0.1:5173", "localhost:5173", "smartcart.local", "smartcart.local:80"));
            Set<String> allowedOrigins = new java.util.HashSet<>(Set.of("http://127.0.0.1:8787", "http://localhost:8787", "http://127.0.0.1:5173", "http://localhost:5173", "http://smartcart.local"));
            allowedHosts.add("127.0.0.1:"+webPort);
            allowedHosts.add("localhost:"+webPort);
            String extraHosts = System.getenv().getOrDefault("WEB_ALLOWED_HOSTS", "");
            String extraOrigins = System.getenv().getOrDefault("WEB_ALLOWED_ORIGINS", "");
            if (!extraHosts.isBlank()) allowedHosts.addAll(Arrays.stream(extraHosts.split(",")).map(String::trim).filter(v -> !v.isBlank()).collect(java.util.stream.Collectors.toSet()));
            if (!extraOrigins.isBlank()) allowedOrigins.addAll(Arrays.stream(extraOrigins.split(",")).map(String::trim).filter(v -> !v.isBlank()).collect(java.util.stream.Collectors.toSet()));
            if (!allowedHosts.contains(Objects.toString(host,""))) { reply(x,403,Map.of("code","ACCESS_DENIED")); return; }
            if (origin != null && !allowedOrigins.contains(origin)) { reply(x,403,Map.of("code","ACCESS_DENIED")); return; }
            String path = x.getRequestURI().getPath();
            boolean protocol = path.startsWith("/oauth2/");
            boolean protocolForm = protocol && Objects.toString(x.getRequestHeaders().getFirst("Content-Type"), "").startsWith("application/x-www-form-urlencoded");
            if (!Set.of("GET","POST","PUT","PATCH","DELETE").contains(x.getRequestMethod())) { reply(x,405,Map.of("code","METHOD_NOT_ALLOWED")); return; }
            if (!x.getRequestMethod().equals("GET") && !protocolForm && (origin == null || !Objects.toString(x.getRequestHeaders().getFirst("Content-Type"), "").startsWith("application/json"))) { reply(x,403,Map.of("code","ACCESS_DENIED")); return; }
            x.getResponseHeaders().set("Cache-Control", "no-store");
            x.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
            x.getResponseHeaders().set("X-Frame-Options", "DENY");
            x.getResponseHeaders().set("Referrer-Policy", "no-referrer");
            if (path.startsWith("/api/") || protocol || path.equals("/.well-known/openid-configuration")) { proxy(x); return; }
            if (path.startsWith("/bridge/")) { card(x,path); return; }
            if (!x.getRequestMethod().equals("GET")) { reply(x,405,Map.of("code","METHOD_NOT_ALLOWED")); return; }
            Path file = web.resolve(path.substring(1)).normalize();
            if (!file.startsWith(web)) { reply(x,403,Map.of("code","ACCESS_DENIED")); return; }
            if (!Files.isRegularFile(file)) file = web.resolve("index.html");
            if (!Files.isRegularFile(file)) { reply(x,503,Map.of("code","WEB_BUILD_REQUIRED")); return; }
            String name = file.getFileName().toString();
            String type = name.endsWith(".js") ? "text/javascript" : name.endsWith(".css") ? "text/css" : name.endsWith(".svg") ? "image/svg+xml" : "text/html";
            x.getResponseHeaders().set("Content-Type",type+"; charset=utf-8");
            x.getResponseHeaders().set("Content-Security-Policy", "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; connect-src 'self' http://127.0.0.1:18787 http://localhost:18787; object-src 'none'; base-uri 'none'; frame-ancestors 'none'");
            byte[] bytes = Files.readAllBytes(file); x.sendResponseHeaders(200,bytes.length); x.getResponseBody().write(bytes);
        } catch (CardOperationException e) { reply(x,400,Map.of("code",e.code(),"remainingTries",e.remainingTries())); }
        catch (IllegalArgumentException e) { reply(x,400,Map.of("code","VALIDATION_ERROR")); }
        catch (Exception e) { reply(x,503,Map.of("code",x.getRequestURI().getPath().startsWith("/bridge/")?"CARD_CONNECTION_FAILED":"SERVICE_UNAVAILABLE")); }
        finally { x.close(); }
    }
    private static byte[] body(HttpExchange x) throws Exception {
        byte[] bytes = x.getRequestBody().readNBytes(262145);
        if (bytes.length > 262144) throw new IllegalArgumentException();
        return bytes;
    }
    private static void proxy(HttpExchange x) throws Exception {
        // Fixed authority; never accept a target URL from the browser or follow redirects.
        URI target = URI.create(backend.toString()+x.getRequestURI().toASCIIString());
        var request = HttpRequest.newBuilder(target).timeout(Duration.ofSeconds(25)).header("Accept","application/json").header("Content-Type",Objects.toString(x.getRequestHeaders().getFirst("Content-Type"),"application/json"));
        String authorization = x.getRequestHeaders().getFirst("Authorization");
        if (authorization != null) request.header("Authorization",authorization);
        String cookie=x.getRequestHeaders().getFirst("Cookie");
        if (cookie!=null) request.header("Cookie",cookie);
        var response = HTTP.send(request.method(x.getRequestMethod(),HttpRequest.BodyPublishers.ofByteArray(body(x))).build(),HttpResponse.BodyHandlers.ofInputStream());
        byte[] bytes;
        try (var stream = response.body()) { bytes = stream.readNBytes(2097153); }
        if (bytes.length>2097152) { reply(x,502,Map.of("code","RESPONSE_TOO_LARGE")); return; }
        x.getResponseHeaders().set("Content-Type",response.headers().firstValue("Content-Type").orElse("application/json; charset=utf-8"));
        for(String name:List.of("Set-Cookie","Location","WWW-Authenticate","Retry-After")) {
            if(name.equals("Location") && !x.getRequestURI().getPath().startsWith("/oauth2/")) continue;
            for(String value:response.headers().allValues(name)) x.getResponseHeaders().add(name,value);
        }
        if (bytes.length==0) x.sendResponseHeaders(response.statusCode(),-1);
        else { x.sendResponseHeaders(response.statusCode(),bytes.length); x.getResponseBody().write(bytes); }
    }
    private static void card(HttpExchange x,String path) throws Exception {
        if (path.equals("/bridge/status") && x.getRequestMethod().equals("GET")) { reply(x,200,Map.of("status","UP")); return; }
        if (!Set.of("/bridge/card/read","/bridge/card/sign","/bridge/card/pin").contains(path)) { reply(x,404,Map.of("code","RESOURCE_NOT_FOUND")); return; }
        if (!x.getRequestMethod().equals("POST")) { reply(x,405,Map.of("code","METHOD_NOT_ALLOWED")); return; }
        reply(x,410,Map.of("code","CARD_AGENT_REQUIRED"));
    }
    private static void reply(HttpExchange x,int status,Object data) throws java.io.IOException {
        byte[] bytes = JSON.writeValueAsBytes(data);
        x.getResponseHeaders().set("Content-Type","application/json; charset=utf-8");
        x.getResponseHeaders().set("Cache-Control","no-store");
        x.sendResponseHeaders(status,bytes.length); x.getResponseBody().write(bytes);
    }
}
