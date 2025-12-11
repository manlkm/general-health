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

@WebServlet("/api/health")
public class HealthCheckApiServlet extends HttpServlet {
    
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
        
        // Set JSON content type
        response.setContentType("application/json;charset=UTF-8");
        
        List<HealthCheckResult> results = new ArrayList<>();
        
        // Check datasources
        checkDataSources(results);
        
        // Check REST APIs
        checkRestApis(results);
        
        // Determine overall health status
        boolean allHealthy = results.stream().allMatch(r -> r.isHealthy());
        
        // Set HTTP status code based on health
        if (allHealthy) {
            response.setStatus(HttpServletResponse.SC_OK); // 200
        } else {
            response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE); // 503
        }
        
        // Generate JSON response
        generateJsonResponse(response.getWriter(), results);
    }
    
    private void setSecurityHeaders(HttpServletResponse response) {
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("X-Frame-Options", "DENY");
        response.setHeader("X-XSS-Protection", "1; mode=block");
        response.setHeader("Content-Security-Policy", 
            "default-src 'self'; script-src 'self'; style-src 'self'");
        response.setHeader("Referrer-Policy", "strict-origin-when-cross-origin");
        response.setHeader("Permissions-Policy", "geolocation=(), microphone=(), camera=()");
        
        // CORS headers for API access
        response.setHeader("Access-Control-Allow-Origin", "*");
        response.setHeader("Access-Control-Allow-Methods", "GET");
        response.setHeader("Access-Control-Allow-Headers", "Content-Type");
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
    
    private void generateJsonResponse(PrintWriter out, List<HealthCheckResult> results) {
        boolean allHealthy = results.stream().allMatch(r -> r.isHealthy());
        String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        
        // Manual JSON generation (no third-party libraries)
        out.println("{");
        out.println("  \"status\": \"" + (allHealthy ? "HEALTHY" : "UNHEALTHY") + "\",");
        out.println("  \"timestamp\": \"" + timestamp + "\",");
        out.println("  \"checks\": [");
        
        for (int i = 0; i < results.size(); i++) {
            HealthCheckResult result = results.get(i);
            out.println("    {");
            out.println("      \"type\": \"" + escapeJson(result.getType()) + "\",");
            out.println("      \"name\": \"" + escapeJson(result.getName()) + "\",");
            out.println("      \"status\": \"" + (result.isHealthy() ? "OK" : "ERROR") + "\",");
            out.println("      \"message\": \"" + escapeJson(result.getMessage()) + "\",");
            out.println("      \"responseTime\": " + result.getResponseTime());
            out.print("    }");
            
            if (i < results.size() - 1) {
                out.println(",");
            } else {
                out.println();
            }
        }
        
        out.println("  ],");
        out.println("  \"summary\": {");
        out.println("    \"total\": " + results.size() + ",");
        out.println("    \"healthy\": " + results.stream().mapToInt(r -> r.isHealthy() ? 1 : 0).sum() + ",");
        out.println("    \"unhealthy\": " + results.stream().mapToInt(r -> r.isHealthy() ? 0 : 1).sum());
        out.println("  }");
        out.println("}");
    }
    
    private String escapeJson(String text) {
        if (text == null) return "";
        return text.replace("\\", "\\\\")
                  .replace("\"", "\\\"")
                  .replace("\b", "\\b")
                  .replace("\f", "\\f")
                  .replace("\n", "\\n")
                  .replace("\r", "\\r")
                  .replace("\t", "\\t");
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