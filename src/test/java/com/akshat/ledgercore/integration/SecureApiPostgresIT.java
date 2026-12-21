package com.akshat.ledgercore.integration;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.UUID;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ContextConfiguration;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = TestDatabaseGuard.class)
class SecureApiPostgresIT {
    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate jdbc;
    record Identity(UUID id, String token) {}
    Identity alice, bob, outsider, admin;
    UUID a, b, c;

    @BeforeEach
    void setup() throws Exception {
        alice = identity("USER");
        bob = identity("USER");
        outsider = identity("USER");
        admin = identity("ADMIN");
        a = account(alice);
        b = account(bob);
        c = account(outsider);
    }

    @Test
    void dashboardAssetsArePublicButOtherPathsRemainDenied() {
        for (String asset : new String[]{"index.html", "app.mjs", "model.mjs", "styles.css"}) {
            var response = http.getForEntity("/dashboard/" + asset, String.class);
            assertEquals(200, response.getStatusCode().value());
            assertTrue(response.getHeaders().getFirst("Content-Security-Policy").contains("script-src 'self'"));
            assertNull(response.getHeaders().getFirst("Set-Cookie"));
        }
        assertEquals(403, http.getForEntity("/dashboard/unknown.html", String.class).getStatusCode().value());
        assertEquals(403, http.postForEntity("/dashboard/index.html", null, String.class).getStatusCode().value());
    }

    @Test
    void sessionRevealsOnlyAuthenticatedIdentityAndRole() {
        assertCode(call(null, "GET", "/session", null, null), 401, "UNAUTHENTICATED");
        for (Identity principal : new Identity[]{alice, admin}) {
            var result = call(principal, "GET", "/session", null, null);
            assertEquals(200, result.getStatusCode().value());
            assertEquals(2, result.getBody().size());
            assertEquals(principal.id().toString(), result.getBody().path("id").asText());
            assertEquals(principal == admin ? "ADMIN" : "USER", result.getBody().path("role").asText());
            assertNull(result.getHeaders().getFirst("Set-Cookie"));
        }
    }

    @Test
    void outboxMetricsAndRecentEventsAreAdminOnly() {
        assertCode(call(null,"GET","/admin/outbox",null,null),401,"UNAUTHENTICATED");
        assertCode(call(alice,"GET","/admin/outbox",null,null),403,"FORBIDDEN");
        assertCode(call(alice,"GET","/admin/outbox/events",null,null),403,"FORBIDDEN");
        var metrics=call(admin,"GET","/admin/outbox",null,null);
        assertEquals(200,metrics.getStatusCode().value());
        assertTrue(metrics.getBody().path("queue").path("pending").isIntegralNumber());
        assertFalse(metrics.getBody().path("worker").path("enabled").asBoolean());
        fund(a,100);
        var events=call(admin,"GET","/admin/outbox/events?limit=1",null,null);
        assertEquals(200,events.getStatusCode().value());
        assertEquals(1,events.getBody().size());
        assertFalse(events.getBody().get(0).has("leaseToken"));
        assertEquals("FUND",events.getBody().get(0).path("kind").asText());
        assertCode(call(admin,"GET","/admin/outbox/events?limit=101",null,null),400,"INVALID_REQUEST");
    }

    @Test
    void noCredentialsOrInvalidCredentialsAreRejectedWithoutCreatingAccounts() {
        long before = count("SELECT count(*) FROM account");
        assertCode(call(null, "POST", "/accounts", null, null), 401, "UNAUTHENTICATED");
        assertCode(call(new Identity(alice.id(), "0".repeat(64)), "POST", "/accounts", null, null), 401, "UNAUTHENTICATED");
        assertCode(call(new Identity(alice.id(), "malformed"), "POST", "/accounts", null, null), 401, "UNAUTHENTICATED");
        assertEquals(before, count("SELECT count(*) FROM account"));
    }

    @Test
    void queryAndCookieAndBasicAreNotCredentials() {
        var headers = new HttpHeaders();
        headers.set("Cookie", "token=" + alice.token());
        headers.setBasicAuth("alice", alice.token());
        var basic = http.exchange("/api/v1/accounts", HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
        assertCode(basic, 401, "UNAUTHENTICATED");
        headers.remove("Authorization");
        assertCode(http.exchange("/api/v1/accounts?token=" + alice.token(), HttpMethod.GET,
                new HttpEntity<>(headers), JsonNode.class), 401, "UNAUTHENTICATED");
    }

    @Test
    void duplicateAuthorizationHeadersAreRejected() {
        var headers = new HttpHeaders();
        headers.add("Authorization", "Bearer " + alice.token());
        headers.add("Authorization", "Bearer " + admin.token());
        assertCode(http.exchange("/api/v1/accounts", HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class),
                401, "UNAUTHENTICATED");
    }

    @Test
    void credentialSchemaRejectsInvalidRoleAndDigestAndDuplicateDigest() throws Exception {
        var exception = org.springframework.dao.DataIntegrityViolationException.class;
        assertThrows(exception, () -> jdbc.update("INSERT INTO api_principal(id,role,token_hash) VALUES (?,?,?)",
                UUID.randomUUID(),"ROOT",digest(token())));
        assertThrows(exception, () -> jdbc.update("INSERT INTO api_principal(id,role,token_hash) VALUES (?,?,?)",
                UUID.randomUUID(),"USER",new byte[31]));
        assertThrows(exception, () -> jdbc.update("INSERT INTO api_principal(id,role,token_hash) VALUES (?,?,?)",
                UUID.randomUUID(),"USER",digest(alice.token())));
    }

    @Test
    void disabledCredentialCannotReplayAndRotationPreservesActor() throws Exception {
        fund(a, 100);
        var body = transfer(a,b,"10");
        var first = call(alice,"POST","/transfers","replay",body);
        assertEquals(201, first.getStatusCode().value());
        jdbc.update("UPDATE api_principal SET enabled=false WHERE id=?",alice.id());
        assertCode(call(alice,"POST","/transfers","replay",body),401,"UNAUTHENTICATED");
        String next = token();
        jdbc.update("UPDATE api_principal SET enabled=true,token_hash=? WHERE id=?",digest(next),alice.id());
        assertCode(call(alice,"POST","/transfers","replay",body),401,"UNAUTHENTICATED");
        var replay = call(new Identity(alice.id(),next),"POST","/transfers","replay",body);
        assertEquals(first.getBody(),replay.getBody());
        assertEquals(1,count("SELECT count(*) FROM financial_transaction WHERE actor_id=?",alice.id()));
    }

    @Test
    void roleBoundariesDenyAllAdminOperationsToUsersAndUserOperationsToAdmin() {
        assertCode(call(alice,"POST","/admin/funding","no",funding(a,10)),403,"FORBIDDEN");
        assertCode(call(alice,"POST","/admin/reversals","no","{}"),403,"FORBIDDEN");
        assertCode(call(alice,"GET","/admin/reconciliation",null,null),403,"FORBIDDEN");
        assertCode(call(admin,"POST","/accounts",null,null),403,"FORBIDDEN");
        assertCode(call(admin,"POST","/transfers","no",transfer(a,b,"1")),403,"FORBIDDEN");
        assertCode(call(admin,"GET","/accounts",null,null),403,"FORBIDDEN");
        assertCode(call(alice,"DELETE","/accounts/"+a,null,null),403,"FORBIDDEN");
        assertCode(call(alice,"GET","/unimplemented",null,null),403,"FORBIDDEN");
        assertEquals(0,count("SELECT count(*) FROM idempotency_record WHERE actor_id IN (?,?)",alice.id(),admin.id()));
    }

    @Test
    void accountOwnershipComesFromAuthenticationAndListIsScopedAndBounded() {
        assertEquals(alice.id(),jdbc.queryForObject("SELECT owner_id FROM account WHERE id=?",UUID.class,a));
        assertCode(call(alice,"POST","/accounts",null,"{\"ownerId\":\""+bob.id()+"\"}"),400,"INVALID_REQUEST");
        UUID second = account(alice);
        var page = call(alice,"GET","/accounts?limit=1",null,null).getBody();
        assertNotNull(page);
        assertEquals(1,page.path("items").size());
        var next=call(alice,"GET","/accounts?limit=1&after="+page.path("nextAfter").asText(),null,null).getBody();
        var ids=java.util.Set.of(page.path("items").get(0).path("accountId").asText(),
                next.path("items").get(0).path("accountId").asText());
        assertEquals(java.util.Set.of(a.toString(),second.toString()),ids);
        assertTrue(next.path("nextAfter").isNull());
        assertCode(call(alice,"GET","/accounts?limit=101",null,null),400,"INVALID_REQUEST");
        assertCode(call(alice,"GET","/accounts/"+b,null,null),404,"NOT_FOUND");
        assertCode(call(alice,"GET","/accounts/"+UUID.randomUUID(),null,null),404,"NOT_FOUND");
        assertCode(call(alice,"GET","/accounts/00000000-0000-0000-0000-000000000001",null,null),404,"NOT_FOUND");
    }

    @Test
    void transferAuthorizationPrecedesClaimAndReplay() {
        fund(a,100);
        var body = transfer(a,b,"20");
        assertCode(call(bob,"POST","/transfers","same",body),404,"NOT_FOUND");
        assertEquals(0,count("SELECT count(*) FROM idempotency_record WHERE actor_id=?",bob.id()));
        var first=call(alice,"POST","/transfers","same",body);
        assertEquals(201,first.getStatusCode().value(),first.toString());
        assertEquals(alice.id().toString(),first.getBody().path("actorId").asText());
        assertEquals(first.getBody(),call(alice,"POST","/transfers","same",body).getBody());
        assertCode(call(bob,"POST","/transfers","same",body),404,"NOT_FOUND");
        assertCode(call(alice,"POST","/transfers","same",transfer(a,b,"21")),409,"IDEMPOTENCY_CONFLICT");
        assertEquals(1,count("SELECT count(*) FROM financial_transaction WHERE actor_id=?",alice.id()));
        assertEquals(80,balance(a));
        assertEquals(20,balance(b));
    }

    @Test
    void validRecipientsAndActorScopedKeysAreIndependent() {
        fund(a,100);
        assertCode(call(alice,"POST","/transfers","invalid",transfer(a,UUID.randomUUID(),"10")),404,"NOT_FOUND");
        UUID reserve = UUID.fromString("00000000-0000-0000-0000-000000000001");
        assertCode(call(alice,"POST","/transfers","reserve",transfer(a,reserve,"10")),404,"NOT_FOUND");
        assertEquals(0,count("SELECT count(*) FROM idempotency_record WHERE actor_id=?",alice.id()));
        assertEquals(201,call(alice,"POST","/transfers","same",transfer(a,b,"10")).getStatusCode().value());
        assertEquals(201,call(bob,"POST","/transfers","same",transfer(b,a,"10")).getStatusCode().value());
        assertEquals(100,balance(a)); assertEquals(0,balance(b));
        assertEquals(2,count("SELECT count(*) FROM idempotency_record WHERE actor_id IN (?,?)",alice.id(),bob.id()));
    }

    @Test
    void journalAndTransactionReadsAreScopedToParticipants() {
        fund(a,100);
        var t=call(alice,"POST","/transfers","t",transfer(a,b,"10"));
        assertEquals(201,t.getStatusCode().value(),t.toString());
        String id=t.getBody().path("transactionId").asText();
        var aliceRead=call(alice,"GET","/transactions/"+id,null,null);
        assertEquals(200,aliceRead.getStatusCode().value());
        assertEquals(aliceRead.getBody(),call(bob,"GET","/transactions/"+id,null,null).getBody());
        assertFalse(aliceRead.getBody().has("actorId"));
        var journal=call(bob,"GET","/transactions/"+id+"/journal",null,null);
        assertEquals(200,journal.getStatusCode().value());
        assertEquals(2,journal.getBody().path("postings").size());
        assertCode(call(outsider,"GET","/transactions/"+id,null,null),404,"NOT_FOUND");
        assertCode(call(outsider,"GET","/transactions/"+id+"/journal",null,null),404,"NOT_FOUND");
        assertCode(call(outsider,"GET","/accounts/"+a+"/transactions",null,null),404,"NOT_FOUND");
        var history=call(bob,"GET","/accounts/"+b+"/transactions",null,null);
        assertEquals(200,history.getStatusCode().value());
        assertEquals(id,history.getBody().path("items").get(0).path("transactionId").asText());
    }

    @Test
    void adminFundingReversalAndReconciliationUseExistingKeyedProtocol() {
        var fund=fund(a,100);
        assertEquals(fund.getBody(),call(admin,"POST","/admin/funding","fund",funding(a,100)).getBody());
        var t=call(alice,"POST","/transfers","t",transfer(a,b,"30"));
        assertEquals(201,t.getStatusCode().value(),t.toString());
        String body="{\"originalTransactionId\":\""+t.getBody().path("transactionId").asText()+"\"}";
        var r=call(admin,"POST","/admin/reversals","reverse",body);
        assertEquals(201,r.getStatusCode().value(),r.toString());
        assertEquals(admin.id().toString(),r.getBody().path("actorId").asText());
        assertEquals(r.getBody(),call(admin,"POST","/admin/reversals","reverse",body).getBody());
        assertCode(call(admin,"POST","/admin/reversals","new",body),409,"ALREADY_REVERSED");
        assertEquals(100,balance(a)); assertEquals(0,balance(b));
        var report=call(admin,"GET","/admin/reconciliation",null,null);
        assertEquals(200,report.getStatusCode().value(),report.toString());
        assertTrue(report.getBody().path("discrepancies").isEmpty());
    }

    @Test
    void durableRejectionReturnsSameStatusAndBodyAfterFunding() {
        var body=transfer(a,b,"10");
        assertCode(call(alice,"POST","/transfers","r",body),422,"INSUFFICIENT_FUNDS");
        fund(a,100);
        assertCode(call(alice,"POST","/transfers","r",body),422,"INSUFFICIENT_FUNDS");
        assertEquals(201,call(alice,"POST","/transfers","retry",body).getStatusCode().value());
    }

    @ParameterizedTest
    @ValueSource(strings={"1.5","1e2","\"100\"","true","null","0","-1","1000000000001","9223372036854775808","[]","{}"})
    void invalidMinorUnitsNeverClaimKey(String value) {
        assertCode(call(alice,"POST","/transfers","invalid",transfer(a,b,value)),400,"INVALID_REQUEST");
        assertEquals(0,count("SELECT count(*) FROM idempotency_record WHERE actor_id=?",alice.id()));
    }

    @Test
    void invalidHeadersAndMassAssignmentAndDuplicateKeysNeverClaimKey() {
        String body=transfer(a,b,"10");
        assertCode(call(alice,"POST","/transfers",null,body),400,"INVALID_REQUEST");
        assertCode(call(alice,"POST","/transfers","bad key",body),400,"INVALID_REQUEST");
        assertCode(call(alice,"POST","/transfers","x",body.replace("}",",\"actorId\":\""+admin.id()+"\"}")),400,"INVALID_REQUEST");
        assertCode(call(alice,"POST","/transfers","x",body.replace("}",",\"amountMinor\":20}")),400,"INVALID_REQUEST");
        assertCode(call(alice,"POST","/transfers","x",body+" {}"),400,"INVALID_REQUEST");
        assertEquals(0,count("SELECT count(*) FROM idempotency_record WHERE actor_id=?",alice.id()));
    }

    private Identity identity(String role) throws Exception {
        UUID id=UUID.randomUUID(); String token=token();
        jdbc.update("INSERT INTO api_principal(id,role,token_hash) VALUES (?,?,?)",id,role,digest(token));
        return new Identity(id,token);
    }

    private static byte[] digest(String token) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
    }
    private static String token() {
        byte[] bytes=new byte[32]; new SecureRandom().nextBytes(bytes); return HexFormat.of().formatHex(bytes);
    }
    private UUID account(Identity identity) {
        var response=call(identity,"POST","/accounts",null,null);
        assertEquals(201,response.getStatusCode().value(),response.toString());
        assertFalse(response.getHeaders().containsKey(HttpHeaders.SET_COOKIE));
        return UUID.fromString(response.getBody().path("accountId").asText());
    }
    private ResponseEntity<JsonNode> fund(UUID account,long amount) {
        var response=call(admin,"POST","/admin/funding","fund",funding(account,amount));
        assertEquals(201,response.getStatusCode().value(),response.toString()); return response;
    }
    private long balance(UUID id) { return count("SELECT normal_balance_minor FROM account_balance WHERE account_id=?",id); }
    private long count(String sql,Object... args) { return jdbc.queryForObject(sql,Long.class,args); }
    private static String funding(UUID to,long amount) {
        return "{\"destinationAccountId\":\""+to+"\",\"currency\":\"INR\",\"amountMinor\":"+amount+"}";
    }
    private static String transfer(UUID from,UUID to,String amount) {
        return "{\"sourceAccountId\":\""+from+"\",\"destinationAccountId\":\""+to+"\",\"currency\":\"INR\",\"amountMinor\":"+amount+"}";
    }
    private ResponseEntity<JsonNode> call(Identity identity,String method,String path,String key,String body) {
        var headers=new HttpHeaders();
        if(identity!=null) headers.setBearerAuth(identity.token());
        if(key!=null) headers.set("Idempotency-Key",key);
        if(body!=null) headers.setContentType(MediaType.APPLICATION_JSON);
        return http.exchange("/api/v1"+path,HttpMethod.valueOf(method),new HttpEntity<>(body,headers),JsonNode.class);
    }
    private static void assertCode(ResponseEntity<JsonNode> response,int status,String code) {
        assertEquals(status,response.getStatusCode().value(),response.toString());
        assertEquals(code,response.getBody().path("code").asText());
    }
}
