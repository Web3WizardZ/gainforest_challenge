package com.gainforest.archiver;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Main class for the Ecocert Archival Pipeline
 */
public class EcocertArchiverMain {
    private static final Logger logger = LoggerFactory.getLogger(EcocertArchiverMain.class);

    // Configuration (env overrides, with safe defaults)
    private static final String IPFS_API_URL = System.getenv().getOrDefault("IPFS_API_URL", "http://localhost:5001");
    private static final String DB_URL = System.getenv().getOrDefault("DB_URL", "jdbc:postgresql://localhost:5432/ecocert_archive");
    private static final String DB_USER = System.getenv().getOrDefault("DB_USER", "postgres");
    private static final String DB_PASS = System.getenv().getOrDefault("DB_PASS", "password");

    // Test ecocerts
    private static final String[] ECOCERTS = {
        "42220-0x16bA53B74c234C870c61EFC04cD418B8f2865959-31305977756726338638630463883722675453952",
        "42220-0x16bA53B74c234C870c61EFC04cD418B8f2865959-31646260123647277102093838491154443665408"
    };

    // Shared HTTP client & JSON mapper
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build();

    private static final ObjectMapper JSON = new ObjectMapper();

    public static void main(String[] args) {
        System.out.println("=== Ecocert Archival Pipeline Starting ===");
        System.out.println("Java version: " + System.getProperty("java.version"));
        System.out.println("IPFS API: " + IPFS_API_URL);
        System.out.println("Database: " + DB_URL);

        EcocertArchiverMain archiver = new EcocertArchiverMain();

        try {
            archiver.run();
            System.out.println("✅ Pipeline completed successfully!");
        } catch (Exception e) {
            System.err.println("❌ Pipeline failed: " + e.getMessage());
            e.printStackTrace();
            System.exit(1);
        }
    }

    public void run() throws Exception {
        // 1) DB connectivity
        testDatabaseConnection();

        // 2) IPFS connectivity (must be POST; GET returns 405)
        testIPFSConnection();

        // 3) Ensure DB schema exists
        initializeDatabase();

        // 4) Process demo ecocerts
        for (String ecocertId : ECOCERTS) {
            System.out.println("\n--- Processing ecocert: " + ecocertId + " ---");
            processEcocert(ecocertId);
        }
    }

    private void testDatabaseConnection() throws Exception {
        System.out.println("Testing database connection...");
        try (java.sql.Connection conn = DriverManager.getConnection(DB_URL, DB_USER, DB_PASS)) {
            try (PreparedStatement ps = conn.prepareStatement("SELECT 1")) {
                ps.execute();
            }
            System.out.println("✅ Database connection successful");
        } catch (SQLException e) {
            System.err.println("❌ Database connection failed: " + e.getMessage());
            throw e;
        }
    }

    private void testIPFSConnection() throws Exception {
        System.out.println("Testing IPFS connection...");
        // IPFS HTTP API requires POST for /api/v0/* endpoints
        Request req = new Request.Builder()
            .url(slashJoin(IPFS_API_URL, "/api/v0/version"))
            .post(new FormBody.Builder().build())  // empty form body; POST required
            .header("Content-Type", "application/x-www-form-urlencoded")
            .build();

        try (Response resp = HTTP.newCall(req).execute()) {
            if (resp.isSuccessful()) {
                String body = resp.body() != null ? resp.body().string() : "";
                System.out.println("✅ IPFS connection successful: " + body);
            } else {
                throw new Exception("IPFS returned: " + resp.code());
            }
        } catch (Exception e) {
            System.err.println("❌ IPFS connection failed: " + e.getMessage());
            throw e;
        }
    }

    private void initializeDatabase() throws SQLException {
        System.out.println("Initializing database...");
        String createTableSql = """
            CREATE TABLE IF NOT EXISTS archived_links (
                id SERIAL PRIMARY KEY,
                ecocert_id VARCHAR(200) NOT NULL,
                original_url TEXT NOT NULL,
                ipfs_cid VARCHAR(100) NOT NULL,
                content_type VARCHAR(100),
                archived_at TIMESTAMP DEFAULT NOW(),
                UNIQUE(ecocert_id, original_url)
            )
            """;

        try (java.sql.Connection conn = DriverManager.getConnection(DB_URL, DB_USER, DB_PASS);
             Statement stmt = conn.createStatement()) {
            stmt.execute(createTableSql);
            System.out.println("✅ Database initialized successfully");
        }
    }

    private void processEcocert(String ecocertId) throws Exception {
        // Step 1: Get mock proof of impact data
        String mockData = getMockProofOfImpactData();
        System.out.println("Mock data: " + mockData);

        // Step 2: Extract URLs
        List<String> urls = extractUrls(mockData);
        System.out.println("Found " + urls.size() + " URLs: " + urls);

        // Step 3: Process each URL
        for (String url : urls) {
            System.out.println("Processing URL: " + url);

            // For demo: create mock content
            byte[] mockContent = ("Mock content for " + url).getBytes();
            String fileName = "mock-file.txt";

            // Upload to IPFS
            String ipfsCid = uploadToIPFS(mockContent, fileName);

            if (ipfsCid != null && !ipfsCid.isBlank()) {
                // Record in database
                recordInDatabase(ecocertId, url, ipfsCid, "text/plain");
                System.out.println("✅ Archived: " + url + " -> " + ipfsCid);
            } else {
                System.out.println("❌ Failed to upload: " + url);
            }
        }
    }

    private String getMockProofOfImpactData() {
        return """
            {
                "sources": "https://drive.google.com/file/d/1234567890/view?usp=sharing",
                "description": "Forest restoration project documentation at https://docs.google.com/document/d/sample123/edit",
                "images": "https://imgur.com/sample456"
            }
            """;
    }

    private List<String> extractUrls(String content) {
        List<String> urls = new ArrayList<>();
        Pattern urlPattern = Pattern.compile("https?://[^\\s<>\"{}|\\\\^`\\[\\]]+");

        try {
            JsonNode json = JSON.readTree(content);
            extractUrlsFromJson(json, urls, urlPattern);
        } catch (Exception e) {
            // If not JSON, treat as plain text
            Matcher matcher = urlPattern.matcher(content);
            while (matcher.find()) {
                urls.add(matcher.group().trim());
            }
        }

        // Filter for allowed domains
        Set<String> allowed = Set.of("drive.google.com", "docs.google.com", "imgur.com", "github.com");
        return urls.stream()
            .filter(u -> allowed.stream().anyMatch(u::contains))
            .distinct()
            .toList();
    }

    private void extractUrlsFromJson(JsonNode node, List<String> urls, Pattern urlPattern) {
        if (node.isTextual()) {
            Matcher matcher = urlPattern.matcher(node.asText());
            while (matcher.find()) {
                urls.add(matcher.group().trim());
            }
        } else if (node.isArray()) {
            for (JsonNode child : node) {
                extractUrlsFromJson(child, urls, urlPattern);
            }
        } else if (node.isObject()) {
            node.fields().forEachRemaining(entry ->
                extractUrlsFromJson(entry.getValue(), urls, urlPattern)
            );
        }
    }

    private String uploadToIPFS(byte[] content, String fileName) {
        try {
            RequestBody fileBody = RequestBody.create(MediaType.parse("application/octet-stream"), content);
            RequestBody multipart = new MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("file", fileName, fileBody)
                // You can add options if you want: .addFormDataPart("pin", "true")
                .build();

            Request req = new Request.Builder()
                .url(slashJoin(IPFS_API_URL, "/api/v0/add"))
                .post(multipart)
                .build();

            try (Response resp = HTTP.newCall(req).execute()) {
                if (!resp.isSuccessful()) {
                    System.err.println("IPFS upload failed: HTTP " + resp.code());
                    return null;
                }
                String body = resp.body() != null ? resp.body().string() : "";
                String cid = extractCidFromAddResponse(body);
                if (cid == null || cid.isBlank()) {
                    System.err.println("IPFS upload returned no CID. Raw: " + body);
                    return null;
                }
                return cid;
            }
        } catch (Exception e) {
            System.err.println("Error uploading to IPFS: " + e.getMessage());
            return null;
        }
    }

    /** Extracts a CID from /api/v0/add which may return JSON or NDJSON lines. */
    private String extractCidFromAddResponse(String body) {
        String lastCid = null;
        try (Scanner scanner = new Scanner(body)) {
            while (scanner.hasNextLine()) {
                String line = scanner.nextLine().trim();
                if (line.isEmpty()) continue;
                try {
                    JsonNode n = JSON.readTree(line);
                    // Kubo classic: {"Name":"file","Hash":"Qm...","Size":"..."}
                    if (n.hasNonNull("Hash")) {
                        lastCid = n.get("Hash").asText();
                    } else if (n.has("Cid")) {
                        // Some variants: {"Cid":{"/":"bafy..."}}
                        JsonNode cidNode = n.get("Cid");
                        if (cidNode != null && cidNode.has("/")) {
                            lastCid = cidNode.get("/").asText();
                        }
                    }
                } catch (Exception ignore) {
                    // not JSON (unlikely), fall through
                }
            }
        }
        return lastCid;
    }

    private void recordInDatabase(String ecocertId, String originalUrl, String ipfsCid, String contentType) throws SQLException {
        String sql = """
            INSERT INTO archived_links (ecocert_id, original_url, ipfs_cid, content_type)
            VALUES (?, ?, ?, ?)
            ON CONFLICT (ecocert_id, original_url)
            DO UPDATE SET ipfs_cid = EXCLUDED.ipfs_cid, archived_at = NOW()
            """;

        try (java.sql.Connection conn = DriverManager.getConnection(DB_URL, DB_USER, DB_PASS);
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, ecocertId);
            ps.setString(2, originalUrl);
            ps.setString(3, ipfsCid);
            ps.setString(4, contentType);
            ps.executeUpdate();
        }
    }

    /** Safely joins a base URL and path with a single slash. */
    private static String slashJoin(String base, String path) {
        if (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        return base + path;
    }
}
