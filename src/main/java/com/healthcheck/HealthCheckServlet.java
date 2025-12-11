package com.healthcheck;

import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import javax.naming.Context;
import javax.naming.InitialContext;
import javax.sql.DataSource;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import java.security.cert.X509Certificate;
import java.security.NoSuchAlgorithmException;
import java.security.KeyManagementException;

@WebServlet("/health")
public class HealthCheckServlet extends HttpServlet {
    
    private Properties config;
    private HttpClient httpClient;
    
    @Override
    public void init() throws ServletException {
        super.init();
        loadConfiguration();
        initializeHttpClient();
    }
    
    private void loadConfiguration() throws ServletException {
        config = new Properties();
        try (InputStream input = getClass().getClassLoader().getResourceAsStream("healthcheck.properties")) {
            if (input == null) {
                throw new ServletException("Unable to find healthcheck.properties");
            }
            config.load(input);
        } catch (IOException e) {
            throw new ServletException("Error loading configuration", e);
        }
    }
    
    private void initializeHttpClient() throws ServletException {
        try {
            // Create trust manager that accepts all certificates
            TrustManager[] trustAllCerts = new TrustManager[] {
                new X509TrustManager() {
                    public X509Certificate[] getAcceptedIssuers() { return null; }
                    public void checkClientTrusted(X509Certificate[] certs, String authType) {}
                    public void checkServerTrusted(X509Certificate[] certs, String authType) {}
                }
            };
            
            SSLContext sslContext = SSLContext.getInstance("TLS");
            sslContext.init(null, trustAllCerts, new java.security.SecureRandom());
            
            // Get HTTP timeout from properties (default to 10 seconds)
            int httpTimeout = Integer.parseInt(config.getProperty("http.timeout", "10"));
            
            httpClient = HttpClient.newBuilder()
                .sslContext(sslContext)
                .connectTimeout(Duration.ofSeconds(httpTimeout))
                .build();
        } catch (NoSuchAlgorithmException | KeyManagementException e) {
            throw new ServletException("Error initializing HTTP client", e);
        }
    }
    
    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response) 
            throws ServletException, IOException {
        
        // Set security headers
        setSecurityHeaders(response);
        
        response.setContentType("text/html;charset=UTF-8");
        
        List<HealthCheckResult> results = new ArrayList<>();
        
        // Check datasources
        checkDataSources(results);
        
        // Check REST APIs
        checkRestApis(results);
        
        // Generate HTML response
        generateHtmlResponse(response.getWriter(), results);
    }
    
    private void setSecurityHeaders(HttpServletResponse response) {
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("X-Frame-Options", "DENY");
        response.setHeader("X-XSS-Protection", "1; mode=block");
        response.setHeader("Content-Security-Policy", 
            "default-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'");
        response.setHeader("Referrer-Policy", "strict-origin-when-cross-origin");
        response.setHeader("Permissions-Policy", "geolocation=(), microphone=(), camera=()");
        
        // Set secure cookie attributes (if using cookies)
        response.setHeader("Set-Cookie", "JSESSIONID=; Secure; HttpOnly; SameSite=Strict");
    }
    
    private void checkDataSources(List<HealthCheckResult> results) {
        String datasourceNames = config.getProperty("datasources", "");
        if (!datasourceNames.isEmpty()) {
            String[] names = datasourceNames.split(",");
            for (String name : names) {
                name = name.trim();
                results.add(checkDataSource(name));
            }
        }
    }
    
    private HealthCheckResult checkDataSource(String jndiName) {
        long startTime = System.currentTimeMillis();
        try {
            Context ctx = new InitialContext();
            DataSource ds = (DataSource) ctx.lookup("java:/" + jndiName);
            
            // Get connection timeout from properties (default to 10 seconds)
            int connectionTimeout = Integer.parseInt(config.getProperty("connection.timeout", "10"));
            
            try (Connection conn = ds.getConnection()) {
                // Simple validation query with configurable timeout
                if (conn.isValid(connectionTimeout)) {
                    long duration = System.currentTimeMillis() - startTime;
                    return new HealthCheckResult("DataSource", jndiName, true, 
                        "Connection successful", duration);
                } else {
                    long duration = System.currentTimeMillis() - startTime;
                    return new HealthCheckResult("DataSource", jndiName, false, 
                        "Connection validation failed (timeout: " + connectionTimeout + "s)", duration);
                }
            }
        } catch (Exception e) {
            long duration = System.currentTimeMillis() - startTime;
            return new HealthCheckResult("DataSource", jndiName, false, 
                "Error: " + e.getMessage(), duration);
        }
    }
    
    private void checkRestApis(List<HealthCheckResult> results) {
        String apiUrls = config.getProperty("rest.apis", "");
        if (!apiUrls.isEmpty()) {
            String[] urls = apiUrls.split(",");
            for (String url : urls) {
                url = url.trim();
                results.add(checkRestApi(url));
            }
        }
    }
    
    private HealthCheckResult checkRestApi(String url) {
        long startTime = System.currentTimeMillis();
        try {
            // Get HTTP timeout from properties (default to 10 seconds)
            int httpTimeout = Integer.parseInt(config.getProperty("http.timeout", "10"));
            
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(httpTimeout))
                .GET()
                .build();
            
            HttpResponse<String> response = httpClient.send(request, 
                HttpResponse.BodyHandlers.ofString());
            
            long duration = System.currentTimeMillis() - startTime;
            
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                return new HealthCheckResult("REST API", url, true, 
                    "HTTP " + response.statusCode(), duration);
            } else {
                return new HealthCheckResult("REST API", url, false, 
                    "HTTP " + response.statusCode(), duration);
            }
        } catch (Exception e) {
            long duration = System.currentTimeMillis() - startTime;
            return new HealthCheckResult("REST API", url, false, 
                "Error: " + e.getMessage(), duration);
        }
    }
    
    private void generateHtmlResponse(PrintWriter out, List<HealthCheckResult> results) {
        boolean allHealthy = results.stream().allMatch(r -> r.isHealthy());
        
        out.println("<!DOCTYPE html>");
        out.println("<html lang=\"en\">");
        out.println("<head>");
        out.println("    <meta charset=\"UTF-8\">");
        out.println("    <meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\">");
        out.println("    <title>Health Check Status</title>");
        out.println("    <style>");
        out.println("        body { font-family: Arial, sans-serif; margin: 20px; background-color: #f5f5f5; }");
        out.println("        .container { max-width: 1200px; margin: 0 auto; background: white; padding: 20px; border-radius: 8px; box-shadow: 0 2px 4px rgba(0,0,0,0.1); }");
        out.println("        .header { text-align: center; margin-bottom: 30px; }");
        out.println("        .status-overall { padding: 15px; border-radius: 5px; text-align: center; font-weight: bold; margin-bottom: 20px; }");
        out.println("        .status-healthy { background-color: #d4edda; color: #155724; border: 1px solid #c3e6cb; }");
        out.println("        .status-unhealthy { background-color: #f8d7da; color: #721c24; border: 1px solid #f5c6cb; }");
        out.println("        table { width: 100%; border-collapse: collapse; margin-top: 20px; }");
        out.println("        th, td { padding: 12px; text-align: left; border-bottom: 1px solid #ddd; }");
        out.println("        th { background-color: #f8f9fa; font-weight: bold; }");
        out.println("        .status-ok { color: #28a745; font-weight: bold; }");
        out.println("        .status-error { color: #dc3545; font-weight: bold; }");
        out.println("        .timestamp { text-align: center; margin-top: 20px; color: #6c757d; font-size: 0.9em; }");
        out.println("    </style>");
        out.println("</head>");
        out.println("<body>");
        out.println("    <div class=\"container\">");
        out.println("        <div class=\"header\">");
        out.println("            <h1>System Health Check</h1>");
        out.println("        </div>");
        
        // Overall status
        out.println("        <div class=\"status-overall " + 
            (allHealthy ? "status-healthy" : "status-unhealthy") + "\">");
        out.println("            Overall Status: " + (allHealthy ? "HEALTHY" : "UNHEALTHY"));
        out.println("        </div>");
        
        // Results table
        out.println("        <table>");
        out.println("            <thead>");
        out.println("                <tr>");
        out.println("                    <th>Type</th>");
        out.println("                    <th>Name</th>");
        out.println("                    <th>Status</th>");
        out.println("                    <th>Message</th>");
        out.println("                    <th>Response Time (ms)</th>");
        out.println("                </tr>");
        out.println("            </thead>");
        out.println("            <tbody>");
        
        for (HealthCheckResult result : results) {
            out.println("                <tr>");
            out.println("                    <td>" + escapeHtml(result.getType()) + "</td>");
            out.println("                    <td>" + escapeHtml(result.getName()) + "</td>");
            out.println("                    <td class=\"" + 
                (result.isHealthy() ? "status-ok" : "status-error") + "\">" +
                (result.isHealthy() ? "OK" : "ERROR") + "</td>");
            out.println("                    <td>" + escapeHtml(result.getMessage()) + "</td>");
            out.println("                    <td>" + result.getResponseTime() + "</td>");
            out.println("                </tr>");
        }
        
        out.println("            </tbody>");
        out.println("        </table>");
        
        // Timestamp
        out.println("        <div class=\"timestamp\">");
        out.println("            Last checked: " + 
            LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
        out.println("        </div>");
        
        out.println("    </div>");
        out.println("</body>");
        out.println("</html>");
    }
    
    private String escapeHtml(String text) {
        if (text == null) return "";
        return text.replace("&", "&amp;")
                  .replace("<", "&lt;")
                  .replace(">", "&gt;")
                  .replace("\"", "&quot;")
                  .replace("'", "&#x27;");
    }
    
    private static class HealthCheckResult {
        private final String type;
        private final String name;
        private final boolean healthy;
        private final String message;
        private final long responseTime;
        
        public HealthCheckResult(String type, String name, boolean healthy, 
                               String message, long responseTime) {
            this.type = type;
            this.name = name;
            this.healthy = healthy;
            this.message = message;
            this.responseTime = responseTime;
        }
        
        public String getType() { return type; }
        public String getName() { return name; }
        public boolean isHealthy() { return healthy; }
        public String getMessage() { return message; }
        public long getResponseTime() { return responseTime; }
    }
}