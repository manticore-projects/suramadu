package org.webswing;

import org.webswing.util.AppLogger;
import org.webswing.util.GitRepositoryState;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.Properties;

public class ConfigurationImpl extends Configuration {

    private static final String PREFIX =
            System.getProperty(Constants.BRANDING_PREFIX, "org.webswing");

    private String host = "localhost";

    private boolean http = true;
    private String httpPort = "8080";

    private boolean https;
    private String httpsPort = "8443";
    private String truststore;
    private String truststorePassword;
    private String keystore;
    private String keystorePassword;
    private boolean clientAuthEnabled;

    private String configFile;
    private String propFile;

    private String contextPath = "/";
    private String serverId;

    public static Configuration parse(String[] args) {
        ConfigurationImpl cimpl = (ConfigurationImpl) Configuration.getInstance();
        CommandLineOptions options = new CommandLineOptions();
        options.add("h", "host",
                    "Local interface address where the web server will listen. (localhost)");
        options.add("p", "port",
                    "Http port where the web server will listen. If 0 http is disabled. (8080)");
        options.add("ctx", "contextpath",
                    "Context path where Webswing is deployed.(/)");
        options.add("id", "id",
                    "Server id.(Random uuid if not specified)");
        options.add("s", "sslport",
                    "Https port where the web server will listen. If 0 https is disabled. (0)");
        options.add("ts", "truststore",
                    "Truststore file location for ssl configuration ");
        options.add("tp", "truststorepwd",
                    "Truststore password");
        options.add("ks", "keystore",
                    "Keystore file location for ssl configuration");
        options.add("kp", "keystorepwd",
                    "Keystore password");
        options.add("t", "temp",
                    "The folder where temp folder will be created for the server. (./tmp)");
        options.add("tc", "tempclean",
                    "Delete the content of temp folder. (true)");
        options.add("d", null,
                    "Create new temp folder for every instance (false)");
        options.add("j", "jetty",
                    "Jetty startup configuration file. (./jetty.properties)");
        options.add("c", "config",
                    "Configuration file name. (<suramadu-server.war path>/webswing.config)");
        options.add("pf", "propertiesfile",
                    "Properties file name. (<suramadu-server.war path>/webswing.properties)");

        try {
            // parse the command line arguments
            Map<String, String> line = options.parse(args);
            // read jetty.properties config file
            if (line.get("j") != null) {
                cimpl.readPropertyFile(line.get("j"));
            }

            // override configuration
            if (line.get("h") != null) {
                cimpl.setHost(line.get("h"));
            }

            if (line.get("p") != null) {
                String value = line.get("p");
                cimpl.setHttp("0".equals(value) ? false : true);
                cimpl.setHttpPort(value);
            }

            if (line.get("ctx") != null) {
                String value = line.get("ctx");
                cimpl.setContextPath(value);
            }

            if (line.get("id") != null) {
                String value = line.get("id");
                cimpl.setServerId(value);
            }

            if (line.get("s") != null) {
                String value = line.get("s");
                cimpl.setHttps("0".equals(value) ? false : true);
                cimpl.setHttpsPort(value);
            }

            if (line.get("ts") != null) {
                String value = line.get("ts");
                cimpl.setTruststore(value);
            }

            if (line.get("tp") != null) {
                String value = line.get("tp");
                cimpl.setTruststorePassword(value);
            }

            if (line.get("ks") != null) {
                String value = line.get("ks");
                cimpl.setKeystore(value);
            }

            if (line.get("kp") != null) {
                String value = line.get("kp");
                cimpl.setKeystorePassword(value);
            }

            if (line.get("c") != null) {
                cimpl.setConfigFile(line.get("c"));
            }

            if (line.get("pf") != null) {
                cimpl.setPropertiesFile(line.get("pf"));
            }

            // NOTE: -d, -t and -tc are parsed in main.Main
        } catch (IllegalArgumentException exp) {
            AppLogger.debug(exp.getMessage());
            System.out.println(options.usage(PREFIX));
        } catch (IOException e) {
            AppLogger.error("Server configuration failed.", e);
        }
        return cimpl;
    }

    private void readPropertyFile(String filename) throws IOException {
        Properties prop = new Properties();

        File file = resolveConfigFile(filename);
        InputStream inputStream = new FileInputStream(file);
        prop.load(inputStream);
        setHost(prop.getProperty(PREFIX + ".server.host"));

        setHttp(Boolean.parseBoolean(prop.getProperty(PREFIX + ".server.http", "true")));
        setHttpPort(prop.getProperty(PREFIX + ".server.http.port"));

        setHttps(Boolean.parseBoolean(prop.getProperty(PREFIX + ".server.https", "true")));
        setHttpsPort(prop.getProperty(PREFIX + ".server.https.port"));
        setTruststore(prop.getProperty(PREFIX + ".server.https.truststore"));
        setTruststorePassword(prop.getProperty(PREFIX + ".server.https.truststore.password"));
        setKeystore(prop.getProperty(PREFIX + ".server.https.keystore"));
        setKeystorePassword(prop.getProperty(PREFIX + ".server.https.keystore.password"));

        setClientAuthEnabled(Boolean
                                     .parseBoolean(prop.getProperty(PREFIX + ".server.https.clientAuthEnabled", "false")));
    }

    public String getHost() {
        return host;
    }

    public void setHost(String host) {
        this.host = host;
    }

    public boolean isHttp() {
        return http;
    }

    public void setHttp(boolean http) {
        this.http = http;
    }

    public String getHttpPort() {
        return httpPort;
    }

    public void setHttpPort(String httpPort) {
        this.httpPort = httpPort;
    }

    public boolean isHttps() {
        return https;
    }

    public void setHttps(boolean https) {
        this.https = https;
    }

    public String getHttpsPort() {
        return httpsPort;
    }

    public void setHttpsPort(String httpsPort) {
        this.httpsPort = httpsPort;
    }

    public String getTruststore() {
        return truststore;
    }

    public void setTruststore(String truststore) {
        this.truststore = truststore;
    }

    public String getTruststorePassword() {
        return truststorePassword;
    }

    public void setTruststorePassword(String truststorePassword) {
        this.truststorePassword = truststorePassword;
    }

    public String getKeystorePassword() {
        return keystorePassword;
    }

    public void setKeystorePassword(String keystorePassword) {
        this.keystorePassword = keystorePassword;
    }

    public String getKeystore() {
        return keystore;
    }

    public void setKeystore(String keystore) {
        this.keystore = keystore;
    }

    public String getConfigFile() {
        return configFile;
    }

    @Override
    public String getPropertiesFile() {
        return propFile;
    }

    @Override
    public String getContextPath() {
        return contextPath;
    }

    public void setContextPath(String contextPath) {
        this.contextPath = contextPath;
    }

    public void setConfigFile(String configFile) {
        this.configFile = configFile;
    }

    public void setPropertiesFile(String propFile) {
        this.propFile = propFile;
    }

    @Override
    public String toString() {
        // Unset CLI options print their effective meaning instead of "null": configFile/propFile
        // fall back to the default location next to the WAR (resolved later in CommonUtil), and
        // a missing serverId is generated at startup.
        String version = GitRepositoryState.getInstance().getDescribe();
        if (version == null || version.isBlank()) {
            // Fallback when git.properties is not packaged: Implementation-Version from the
            // launcher JAR manifest (set by suramadu.java-conventions).
            Package pkg = ConfigurationImpl.class.getPackage();
            version = pkg != null && pkg.getImplementationVersion() != null
                      ? pkg.getImplementationVersion()
                      : "(unknown - neither git.properties nor Implementation-Version packaged)";
        }
        return "########################Server Configuration ################################\n"
                       + " host=" + host + "\n http=" + http + "\n httpPort=" + httpPort + "\n https=" + https
                       + "\n httpsPort=" + httpsPort
                       + "\n truststore=" + (truststore != null ? truststore : "(none - JDK default cacerts)")
                       + "\n truststorePassword=***"
                       + "\n keystore=" + (keystore != null ? keystore : "(none - https disabled)")
                       + "\n keystorePassword=***" + "\n clientAuthEnabled=" + clientAuthEnabled
                       + "\n configFile=" + (configFile != null ? configFile : "(default location next to WAR)")
                       + "\n propertiesFile=" + (propFile != null ? propFile : "(default location next to WAR)")
                       + "\n contextPath=" + contextPath
                       + "\n serverId=" + (serverId != null ? serverId : "(generated at startup)")
                       + "\n version=" + version
                       + "\n########################Server Configuration End#############################\n";
    }

    public boolean isClientAuthEnabled() {
        return clientAuthEnabled;
    }

    public void setClientAuthEnabled(boolean clientAuthEnabled) {
        this.clientAuthEnabled = clientAuthEnabled;
    }

    public String getServerId() {
        return serverId;
    }

    public void setServerId(String serverId) {
        this.serverId = serverId;
    }

    @Override
    public File resolveConfigFile(String filename) {
        File file = new File(filename);
        if (!(file.isAbsolute() && file.exists())) {
            file = new File(System.getProperty(Constants.CONFIG_PATH), filename);
        }
        return file;
    }

}