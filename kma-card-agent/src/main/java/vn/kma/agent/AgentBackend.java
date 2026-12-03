package vn.kma.agent;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.Map;

/** Authorization always uses the configured IdP, with redirects disabled. */
public final class AgentBackend {
    private final URI base;
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();
    public AgentBackend(String url){
        base=URI.create(url);
        String host=base.getHost();
        boolean local="127.0.0.1".equals(host)||"localhost".equals(host)||"::1".equals(host);
        if(base.getUserInfo()!=null||host==null||!("https".equals(base.getScheme())||("http".equals(base.getScheme())&&local)))throw new IllegalArgumentException("Agent backend must use HTTPS or loopback HTTP");
    }
    public Map<String,String> view(String bearer) throws CardOperationException {
        if(bearer==null||!bearer.startsWith("Bearer "))throw new CardOperationException("AUTHENTICATION_REQUIRED",401,"Bạn cần đăng nhập.");
        return request("/api/v1/smart-cards/agent-view",bearer,null);
    }
    public Map<String,String> start(String username) throws CardOperationException {
        return request("/api/v1/auth/smart-card/start",null,Map.of("username",username));
    }
    private Map<String,String> request(String path,String bearer,Map<String,Object> body) throws CardOperationException {
        try{
            var builder=HttpRequest.newBuilder(base.resolve(path)).timeout(Duration.ofSeconds(10)).header("Accept","application/json");
            if(bearer!=null)builder.header("Authorization",bearer);
            if(body==null)builder.GET();else builder.header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(JsonUtil.toJsonObject(body)));
            var response=http.send(builder.build(),HttpResponse.BodyHandlers.ofString());
            if(response.statusCode()!=200){
                String code=response.statusCode()==401?"AUTHENTICATION_FAILED":response.statusCode()==403?"CARD_ACCESS_DENIED":"CARD_AUTHORIZATION_UNAVAILABLE";
                throw new CardOperationException(code,response.statusCode(),"Không xác nhận được quyền truy cập thẻ.");
            }
            return JsonUtil.parseFlatObject(response.body());
        }catch(CardOperationException e){throw e;}
        catch(InterruptedException e){Thread.currentThread().interrupt();throw new CardOperationException("CARD_AUTHORIZATION_UNAVAILABLE",503,"Kiểm tra quyền truy cập bị gián đoạn.");}
        catch(Exception e){throw new CardOperationException("CARD_AUTHORIZATION_UNAVAILABLE",503,"Không kết nối được backend để kiểm tra quyền thẻ.");}
    }
}
