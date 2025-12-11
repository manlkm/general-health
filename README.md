# Health Check System

A simple Java 21 servlet-based health check system for JBoss that monitors multiple datasources and RESTful APIs.

## Features

- **Datasource Health Checks**: Connects to multiple JBoss datasources via JNDI
- **REST API Health Checks**: Tests multiple RESTful APIs with SSL certificate bypass
- **Dual Interface**: Both HTML dashboard and RESTful JSON API endpoints
- **Security Headers**: Implements comprehensive security headers (CSP, XSS protection, etc.)
- **HTML Dashboard**: Clean, responsive HTML interface showing health status
- **RESTful API**: JSON endpoint for programmatic access and monitoring integration
- **Configuration-driven**: All datasources and APIs defined in properties file
- **No Third-party Dependencies**: Uses only Java 21 standard libraries and JBoss provided APIs

## Configuration

Edit `src/main/resources/healthcheck.properties`:

```properties
# Datasources (JNDI names in JBoss, comma-separated)
datasources=jdbc/PrimaryDB,jdbc/SecondaryDB,jdbc/CacheDB

# REST APIs to check (comma-separated URLs)
rest.apis=https://api.example.com/health,https://service2.example.com/status

# Timeouts (optional)
connection.timeout=10
http.timeout=10
```

## JBoss Datasource Setup

Configure your datasources in JBoss standalone.xml or domain.xml:

```xml
<datasource jndi-name="java:/jdbc/PrimaryDB" pool-name="PrimaryDB">
    <connection-url>jdbc:postgresql://localhost:5432/primary</connection-url>
    <driver>postgresql</driver>
    <security>
        <user-name>dbuser</user-name>
        <password>dbpass</password>
    </security>
</datasource>
```

## Build and Deploy

### Quick Deployment (Recommended)

Use the automated deployment script:

```bash
# Linux/macOS
./deploy-module.sh $JBOSS_HOME

# Windows
deploy-module.bat %JBOSS_HOME%
```

### Manual Deployment

1. **Build the application**:
   ```bash
   mvn clean package
   ```
   This creates:
   - `target/general-health.war` - Complete application with embedded configuration

2. **Deploy to JBoss/WildFly**:
   ```bash
   # Simple deployment - just copy the WAR file
   cp target/general-health.war $JBOSS_HOME/standalone/deployments/
   ```

3. **Alternative: Deploy using JBoss CLI**:
   ```bash
   $JBOSS_HOME/bin/jboss-cli.sh --connect --file=deploy-cli.cli
   ```

4. **Access the health check**:
   - **HTML Dashboard**: `https://localhost:8443/general-health/health`
   - **RESTful API**: `https://localhost:8443/general-health/api/health`

## Security Features

- **Content Security Policy (CSP)**: Prevents XSS attacks
- **X-Frame-Options**: Prevents clickjacking
- **X-Content-Type-Options**: Prevents MIME sniffing
- **X-XSS-Protection**: Browser XSS filter
- **Secure Cookies**: HttpOnly, Secure, SameSite attributes
- **HTML Escaping**: All user data is properly escaped

## API Endpoints

### HTML Dashboard (`/health`)
Returns a user-friendly HTML page showing:
- Overall system status (HEALTHY/UNHEALTHY)
- Individual component status in a table
- Response times
- Error messages
- Timestamp of last check

### RESTful API (`/api/health`)
Returns JSON response for programmatic access:

```json
{
  "status": "HEALTHY",
  "timestamp": "2025-12-11 22:15:30",
  "checks": [
    {
      "type": "DataSource",
      "name": "jdbc/PrimaryDB",
      "status": "OK",
      "message": "Connection successful",
      "responseTime": 45
    },
    {
      "type": "REST API",
      "name": "https://api.example.com/health",
      "status": "OK",
      "message": "HTTP 200",
      "responseTime": 120
    }
  ],
  "summary": {
    "total": 2,
    "healthy": 2,
    "unhealthy": 0
  }
}
```

**Response Fields**:
- `status`: Overall health status (`HEALTHY` or `UNHEALTHY`)
- `timestamp`: When the check was performed
- `checks[]`: Array of individual health check results
- `summary`: Count of total, healthy, and unhealthy checks

**HTTP Status Codes**:
- `200 OK`: All components are healthy
- `503 Service Unavailable`: One or more components are unhealthy
- `500 Internal Server Error`: Health check system failure (configuration issues, etc.)

**Testing with curl**:
```bash
# Basic test with status code
curl -k -w "\nHTTP Status: %{http_code}\n" https://localhost:8443/general-health/api/health

# Test and exit with non-zero code if unhealthy (useful for scripts)
curl -k -f https://localhost:8443/general-health/api/health

# Pretty-printed JSON with status
curl -k -w "\nHTTP Status: %{http_code}\n" https://localhost:8443/general-health/api/health | jq .
```

## SSL Certificate Bypass

The system automatically bypasses SSL certificate verification for REST API calls, useful for:
- Self-signed certificates
- Internal APIs with invalid certificates
- Development environments

**Note**: Only use this in trusted environments where certificate validation is not critical.

## Requirements

- Java 21
- JBoss EAP 7.x or WildFly 26+
- Maven 3.6+

## Compatibility Notes

If you encounter web.xml parsing errors during deployment:

1. **For older JBoss/WildFly versions**: Replace `web.xml` with `web-legacy.xml`:
   ```bash
   cp src/main/webapp/WEB-INF/web-legacy.xml src/main/webapp/WEB-INF/web.xml
   mvn clean package
   ```

2. **For newer WildFly versions**: The default `web.xml` uses Jakarta EE 5.0 namespace which should work with WildFly 26+

## Project Structure

```
src/
├── main/
│   ├── java/com/healthcheck/
│   │   └── HealthCheckServlet.java
│   ├── resources/
│   │   └── healthcheck.properties
│   └── webapp/
│       ├── WEB-INF/
│       │   └── web.xml
│       └── error.html
├── pom.xml
└── README.md
```

## Configuration Management

### Embedded Configuration

The system uses embedded configuration for simplicity:

- **general-health.war**: Complete application with embedded `healthcheck.properties`
- **Single deployment unit**: No external dependencies or modules required

### Benefits:
- **Simple deployment**: Just one WAR file to deploy
- **Self-contained**: All configuration embedded in the application
- **Easy updates**: Edit properties and rebuild/redeploy
- **No module complexity**: Works with any JBoss/WildFly version

### Environment-Specific Deployment:

1. **Create environment-specific config**:
   ```bash
   # Copy and customize for production
   cp src/main/resources/healthcheck.properties healthcheck-prod.properties
   # Edit healthcheck-prod.properties with production settings
   ```

2. **Build environment-specific WAR**:
   ```bash
   # Replace properties and rebuild
   cp healthcheck-prod.properties src/main/resources/healthcheck.properties
   mvn clean package
   
   # Deploy to production environment
   cp target/general-health.war $JBOSS_PROD_HOME/standalone/deployments/
   ```

3. **Update configuration**:
   ```bash
   # Edit configuration
   vi src/main/resources/healthcheck.properties
   
   # Rebuild and redeploy
   mvn clean package
   cp target/general-health.war $JBOSS_HOME/standalone/deployments/
   
   # Wait for auto-redeploy or restart JBoss/WildFly
   ```

This approach provides simple, reliable configuration management without the complexity of external modules or dependencies.