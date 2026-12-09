// Test di integrazione del modello di riconoscimento dei funghi (M14.4), con chiamate HTTP vere, PostGIS e Redis in
// Testcontainers e un MinIO vero avviato da questa classe, come MediaUploadIT. I file li carica il test, come farebbe
// chi amministra il sistema con mc cp.
package it.unical.geosentinel.mushroom;

import io.minio.BucketExistsArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import it.unical.geosentinel.identity.domain.Role;
import it.unical.geosentinel.support.AbstractIntegrationTest;
import org.assertj.core.data.Offset;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Registrazione, attivazione, rollback e lettura del modello attivo; il catalogo non mostra le schede ridotte.
 */
class MushroomModelIT extends AbstractIntegrationTest {
    private static final String ACCESS_KEY = "test-access-key";
    private static final String SECRET_KEY = "test-secret-key";
    private static final String BUCKET = "geosentinel-media";
    private static final String MODELS = "/api/v1/mushroom-models";
    /** Due specie del catalogo e due schede ridotte, nell'ordine dell'uscita del finto modello. */
    private static final List<String> CLASSES =
            List.of("boletus-edulis", "amanita-phalloides", "amanita-verna", "aleuria-aurantia");

    private static final GenericContainer<?> MINIO =
            new GenericContainer<>(DockerImageName.parse("pgsty/minio:RELEASE.2026-08-04T00-00-00Z"))
                    .withCommand("server", "/data")
                    .withEnv("MINIO_ROOT_USER", ACCESS_KEY)
                    .withEnv("MINIO_ROOT_PASSWORD", SECRET_KEY)
                    .withExposedPorts(9000)
                    .waitingFor(Wait.forHttp("/minio/health/live").forPort(9000));

    static {
        MINIO.start();
    }

    @DynamicPropertySource
    static void minioProperties(DynamicPropertyRegistry registry) {
        registry.add("geosentinel.storage.minio.endpoint", MushroomModelIT::minioUrl);
        registry.add("geosentinel.storage.minio.public-endpoint", MushroomModelIT::minioUrl);
        registry.add("geosentinel.storage.minio.bucket", () -> BUCKET);
    }

    private static String minioUrl() {
        return "http://" + MINIO.getHost() + ":" + MINIO.getMappedPort(9000);
    }

    private final MinioClient admin = MinioClient.builder()
            .endpoint(minioUrl()).region("us-east-1").credentials(ACCESS_KEY, SECRET_KEY).build();

    @BeforeEach
    void createBucket() throws Exception {
        if (!admin.bucketExists(BucketExistsArgs.builder().bucket(BUCKET).build())) {
            admin.makeBucket(MakeBucketArgs.builder().bucket(BUCKET).build());
        }
    }

    /**
     * Un ADMIN registra e attiva una versione; un escursionista legge il modello attivo, scarica dall'URL firmato
     * esattamente il file caricato e ne verifica lo SHA-256. Le classi sono nell'ordine di labels.json, con la
     * pericolosità e mai la commestibilità.
     */
    @Test
    void adminRegistersAndActivatesAndHikerDownloadsTheModel() throws Exception {
        byte[] model = upload("t-1", CLASSES);
        String adminToken = obtainToken(Role.ADMIN);
        String hiker = obtainToken(Role.HIKER);

        assertThat(call(HttpMethod.GET, MODELS + "/current", hiker, null).status()).isEqualTo(404);

        HttpResult registered = register(adminToken, "t-1");
        assertThat(registered.status()).isEqualTo(201);
        JsonNode summary = json(registered.body());
        assertThat(summary.get("active").asBoolean()).isFalse();
        assertThat(summary.get("classCount").asInt()).isEqualTo(4);
        assertThat(summary.get("sha256").asString()).isEqualTo(sha256(model));
        // registrata ma non attiva: l'app non la vede ancora
        assertThat(call(HttpMethod.GET, MODELS + "/current", hiker, null).status()).isEqualTo(404);

        HttpResult activated = call(HttpMethod.PUT, MODELS + "/t-1/active", adminToken, null);
        assertThat(activated.status()).isEqualTo(200);
        assertThat(json(activated.body()).get("active").asBoolean()).isTrue();

        HttpResult current = call(HttpMethod.GET, MODELS + "/current", hiker, null);
        assertThat(current.status()).isEqualTo(200);
        assertThat(current.headers().getCacheControl()).contains("no-store");
        assertThat(current.body()).doesNotContain("edibility").doesNotContain("EDIBLE");
        JsonNode body = json(current.body());
        assertThat(body.get("version").asString()).isEqualTo("t-1");
        assertThat(body.get("sizeBytes").asLong()).isEqualTo(model.length);
        assertThat(body.get("input").get("resize").asInt()).isEqualTo(256);
        assertThat(body.get("threshold").asDouble()).isCloseTo(0.33, Offset.offset(1e-6));

        JsonNode classes = body.get("classes");
        assertThat(classes.valueStream().map(c -> c.get("code").asString()).toList()).isEqualTo(CLASSES);
        assertThat(classes.get(0).get("danger").isNull()).isTrue();             // porcino: nessun avviso, nessun via libera
        assertThat(classes.get(0).get("inCatalogue").asBoolean()).isTrue();
        assertThat(classes.get(1).get("danger").asString()).isEqualTo("DEADLY");
        assertThat(classes.get(2).get("danger").asString()).isEqualTo("DEADLY");   // scheda ridotta con fonte
        assertThat(classes.get(2).get("inCatalogue").asBoolean()).isFalse();
        assertThat(classes.get(3).get("danger").isNull()).isTrue();             // non valutata
        assertThat(classes.get(3).get("commonNameIt").isNull()).isTrue();
        assertThat(classes.get(3).get("inCatalogue").asBoolean()).isFalse();   // danger assente + scheda ridotta = non valutata

        byte[] downloaded = RestClient.builder().requestFactory(new JdkClientHttpRequestFactory()).build()
                .get().uri(URI.create(body.get("modelUrl").asString())).retrieve().body(byte[].class);
        assertThat(downloaded).isEqualTo(model);
        assertThat(sha256(downloaded)).isEqualTo(body.get("sha256").asString());
    }

    /** Attivare una versione spegne le altre; riattivare la precedente è il rollback. Mai due versioni attive. */
    @Test
    void activationKeepsOneActiveModelAndAllowsRollback() throws Exception {
        upload("t-1", CLASSES);
        upload("t-2", CLASSES);
        String adminToken = obtainToken(Role.ADMIN);
        assertThat(register(adminToken, "t-1").status()).isEqualTo(201);
        assertThat(register(adminToken, "t-2").status()).isEqualTo(201);

        for (String version : List.of("t-1", "t-2", "t-1")) {
            assertThat(call(HttpMethod.PUT, MODELS + "/" + version + "/active", adminToken, null).status()).isEqualTo(200);
            assertThat(jdbcTemplate.queryForList("SELECT version FROM mushroom_models WHERE active", String.class))
                    .containsExactly(version);
        }
        // riattivare quella già attiva non cambia nulla
        assertThat(call(HttpMethod.PUT, MODELS + "/t-1/active", adminToken, null).status()).isEqualTo(200);
        assertThat(json(call(HttpMethod.GET, MODELS + "/current", obtainToken(Role.HIKER), null).body())
                .get("version").asString()).isEqualTo("t-1");
        assertThat(call(HttpMethod.PUT, MODELS + "/t-9/active", adminToken, null).status()).isEqualTo(404);
        assertThat(jdbcTemplate.queryForList("SELECT version FROM mushroom_models WHERE active", String.class))
                .containsExactly("t-1");
    }

    /**
     * Attivazioni simultanee di due versioni diverse: ognuna riceve 200 o 409 (indice unico o lock), mai un 500, e alla
     * fine c'è sempre una sola versione attiva.
     */
    @RepeatedTest(5)
    void concurrentActivationsLeaveOneActiveModel() throws Exception {
        upload("t-1", CLASSES);
        upload("t-2", CLASSES);
        String adminToken = obtainToken(Role.ADMIN);
        assertThat(register(adminToken, "t-1").status()).isEqualTo(201);
        assertThat(register(adminToken, "t-2").status()).isEqualTo(201);

        List<Integer> statuses = runConcurrently(10, i ->
                call(HttpMethod.PUT, MODELS + "/t-" + (i % 2 + 1) + "/active", adminToken, null).status());
        assertThat(statuses).allMatch(s -> s == 200 || s == 409).contains(200);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM mushroom_models WHERE active", Integer.class))
                .isEqualTo(1);
    }

    /** Errori della registrazione: permessi, versione doppia, classi sconosciute, file assenti, versione non valida. */
    @Test
    void registrationRejectsInvalidRequests() throws Exception {
        upload("t-1", CLASSES);
        upload("t-bad", List.of("boletus-edulis", "specie-inventata"));
        String adminToken = obtainToken(Role.ADMIN);

        assertThat(register(obtainToken(Role.PARK_MANAGER), "t-1").status()).isEqualTo(403);
        assertThat(call(HttpMethod.PUT, MODELS + "/t-1/active", obtainToken(Role.HIKER), null).status()).isEqualTo(403);
        assertThat(register(null, "t-1").status()).isEqualTo(401);

        assertThat(register(adminToken, "t-1").status()).isEqualTo(201);
        HttpResult duplicate = register(adminToken, "t-1");
        assertThat(duplicate.status()).isEqualTo(409);
        assertThat(isProblemJson(duplicate)).isTrue();

        HttpResult unknown = register(adminToken, "t-bad");
        assertThat(unknown.status()).isEqualTo(422);
        assertThat(json(unknown.body()).get("detail").asString()).contains("specie-inventata");

        assertThat(register(adminToken, "t-missing").status()).isEqualTo(422);
        assertThat(register(adminToken, "../t-1").status()).isEqualTo(400);

        // labels.json di un'altra versione
        put("mushroom-models/t-3/labels.json", labels("t-1", CLASSES));
        put("mushroom-models/t-3/mushrooms-t-3.onnx", new byte[]{1, 2, 3});
        assertThat(register(adminToken, "t-3").status()).isEqualTo(422);

        assertThat(jdbcTemplate.queryForList("SELECT version FROM mushroom_models", String.class)).containsExactly("t-1");
    }

    /**
     * Le schede ridotte non entrano nel catalogo (stesso contratto per l'app di oggi) e un posto non le accetta come
     * specie.
     */
    @Test
    void reducedCardsStayOutOfTheCatalogueAndOfSpots() {
        JsonNode species = json(call(HttpMethod.GET, "/api/v1/mushrooms/species", null, null).body());
        assertThat(species.size()).isEqualTo(11);
        assertThat(species.valueStream().map(s -> s.get("code").asString()).toList())
                .doesNotContain("amanita-verna", "aleuria-aurantia");

        String body = """
                {"location":{"lat":39.3,"lon":16.5},"speciesCode":"amanita-verna","foundOn":"2026-10-01","visibility":"PRIVATE"}
                """;
        assertThat(call(HttpMethod.POST, "/api/v1/mushroom-spots", obtainToken(Role.HIKER), body).status()).isEqualTo(422);
    }

    private HttpResult register(String token, String version) {
        return call(HttpMethod.POST, MODELS, token, "{\"version\":\"" + version + "\"}");
    }

    /** Carica labels.json e un finto modello di 4 KB sotto mushroom-models/<versione>/. */
    private byte[] upload(String version, List<String> classes) throws Exception {
        byte[] model = new byte[4096];
        new Random(version.hashCode()).nextBytes(model);
        put("mushroom-models/" + version + "/labels.json", labels(version, classes));
        put("mushroom-models/" + version + "/mushrooms-" + version + ".onnx", model);
        return model;
    }

    private static byte[] labels(String version, List<String> classes) {
        String codes = String.join("\",\"", classes);
        return """
                {"version":"%s","model":"mobilenetv3_large_100","format":"fp16",
                 "input":{"width":224,"height":224,"resize":256,"mean":[0.485,0.456,0.406],"std":[0.229,0.224,0.225]},
                 "threshold":0.33,"classes":["%s"]}
                """.formatted(version, codes).getBytes(StandardCharsets.UTF_8);
    }

    private void put(String key, byte[] bytes) throws Exception {
        admin.putObject(PutObjectArgs.builder().bucket(BUCKET).object(key)
                .stream(new ByteArrayInputStream(bytes), (long) bytes.length, -1L).build());
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
