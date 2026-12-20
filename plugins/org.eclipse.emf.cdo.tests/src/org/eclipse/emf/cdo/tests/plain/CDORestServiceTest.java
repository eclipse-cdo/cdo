/*
 * Copyright (c) 2026 Eike Stepper (Loehne, Germany) and others.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *    Eike Stepper - initial API and implementation
 */
package org.eclipse.emf.cdo.tests.plain;

import org.eclipse.emf.cdo.server.IRepository;
import org.eclipse.emf.cdo.server.rest.CDORestAuthenticationException;
import org.eclipse.emf.cdo.server.rest.CDORestAuthenticator;
import org.eclipse.emf.cdo.server.rest.CDORestConfiguration;
import org.eclipse.emf.cdo.server.rest.CDORestRepositoryProvider;
import org.eclipse.emf.cdo.server.rest.CDORestRequest;
import org.eclipse.emf.cdo.server.rest.CDORestResponse;
import org.eclipse.emf.cdo.server.rest.CDORestService;
import org.eclipse.emf.cdo.server.rest.jetty.CDORestJettyHandler;
import org.eclipse.emf.cdo.server.rest.jetty.CDORestJettyServer;
import org.eclipse.emf.cdo.server.rest.jetty.StaticResourceMapping;
import org.eclipse.emf.cdo.server.rest.servlet.jakarta.CDORestServlet;
import org.eclipse.emf.cdo.server.spi.rest.ServletPrincipalAuthenticator;
import org.eclipse.emf.cdo.server.spi.rest.StaticBearerTokenAuthenticator;
import org.eclipse.emf.cdo.spi.server.RepositoryFactory;
import org.eclipse.emf.cdo.tests.config.impl.PlainTest;
import org.eclipse.emf.cdo.tests.util.RestJSONTestUtil;

import org.eclipse.net4j.util.collection.Tree;
import org.eclipse.net4j.util.container.ContainerUtil;
import org.eclipse.net4j.util.container.IManagedContainer;
import org.eclipse.net4j.util.lifecycle.LifecycleUtil;

import org.eclipse.jetty.ee11.servlet.FilterHolder;
import org.eclipse.jetty.ee11.servlet.ServletContextHandler;
import org.eclipse.jetty.ee11.servlet.ServletHolder;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.server.handler.ContextHandler;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.Principal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.FilterConfig;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;

/**
 * Exercises REST discovery, error handling, and the real standalone Jetty/Servlet transport without repository or model
 * configuration.
 *
 * @author Eike Stepper
 */
public class CDORestServiceTest extends PlainTest
{
  private final List<CDORestService> activeServices = new ArrayList<>();

  public void testJettyStaticResourcesShareListenerWithREST() throws Exception
  {
    CDORestService service = activateService(new CDORestService(Collections.emptyMap()));
    Path base = Files.createTempDirectory("cdo-rest-static"); //$NON-NLS-1$
    Files.writeString(base.resolve("index.html"), "<h1>Company</h1>", StandardCharsets.UTF_8); //$NON-NLS-1$
    Files.writeString(base.resolve("company.js"), "console.log('company');", StandardCharsets.UTF_8); //$NON-NLS-1$
    Files.writeString(base.resolve("company.css"), "body { color: navy; }", StandardCharsets.UTF_8); //$NON-NLS-1$
    Files.createDirectory(base.resolve("empty")); //$NON-NLS-1$
    Path docs = Files.createDirectory(base.resolve("docs")); //$NON-NLS-1$
    Files.writeString(docs.resolve("index.html"), "<h1>Documentation</h1>", StandardCharsets.UTF_8); //$NON-NLS-1$

    CDORestJettyServer server = new CDORestJettyServer(service, "127.0.0.1", 0, "/cdo", false); //$NON-NLS-1$ //$NON-NLS-2$

    try
    {
      try (server)
      {
        server.addStaticResource(new StaticResourceMapping("/company", base.toString())); //$NON-NLS-1$
        server.addStaticResource(new StaticResourceMapping("/docs", docs.toString())); //$NON-NLS-1$
        server.start();
        String origin = "http://127.0.0.1:" + server.getLocalPort(); //$NON-NLS-1$
        HttpClient client = HttpClient.newHttpClient();

        HttpResponse<String> index = client.send(HttpRequest.newBuilder(URI.create(origin + "/company/")).GET().build(), //$NON-NLS-1$
            HttpResponse.BodyHandlers.ofString());
        assertEquals(200, index.statusCode());
        assertTrue(index.body().contains("Company")); //$NON-NLS-1$

        HttpResponse<String> secondContext = client.send(HttpRequest.newBuilder(URI.create(origin + "/docs/")).GET().build(), //$NON-NLS-1$
            HttpResponse.BodyHandlers.ofString());
        assertEquals(200, secondContext.statusCode());
        assertTrue(secondContext.body().contains("Documentation")); //$NON-NLS-1$

        HttpResponse<String> script = client.send(HttpRequest.newBuilder(URI.create(origin + "/company/company.js")).GET().build(), //$NON-NLS-1$
            HttpResponse.BodyHandlers.ofString());
        assertEquals(200, script.statusCode());
        assertTrue(script.headers().firstValue("Content-Type").orElse("").contains("javascript")); //$NON-NLS-1$ //$NON-NLS-2$

        HttpResponse<String> style = client.send(HttpRequest.newBuilder(URI.create(origin + "/company/company.css")).GET().build(), //$NON-NLS-1$
            HttpResponse.BodyHandlers.ofString());
        assertEquals(200, style.statusCode());
        assertTrue(style.headers().firstValue("Content-Type").orElse("").contains("css")); //$NON-NLS-1$ //$NON-NLS-2$

        HttpResponse<String> listing = client.send(HttpRequest.newBuilder(URI.create(origin + "/company/empty/")).GET().build(), //$NON-NLS-1$
            HttpResponse.BodyHandlers.ofString());
        assertTrue(listing.statusCode() >= 400);

        HttpResponse<String> missing = client.send(HttpRequest.newBuilder(URI.create(origin + "/company/missing.txt")).GET().build(), //$NON-NLS-1$
            HttpResponse.BodyHandlers.ofString());
        assertEquals(404, missing.statusCode());

        HttpResponse<String> outside = client.send(HttpRequest.newBuilder(URI.create(origin + "/company/%2e%2e%2fsecret.txt")).GET().build(), //$NON-NLS-1$
            HttpResponse.BodyHandlers.ofString());
        assertTrue(outside.statusCode() >= 400);

        HttpResponse<String> rest = client.send(HttpRequest.newBuilder(URI.create(origin + "/cdo/api/cdo/v1/capabilities")).GET().build(), //$NON-NLS-1$
            HttpResponse.BodyHandlers.ofString());
        assertEquals(200, rest.statusCode());
        assertTrue(rest.body().contains("resourceCreation")); //$NON-NLS-1$
        assertTrue(server.isStarted());
      }

      assertFalse(server.isStarted());
    }
    finally
    {
      Files.deleteIfExists(base.resolve("empty")); //$NON-NLS-1$
      Files.deleteIfExists(base.resolve("index.html")); //$NON-NLS-1$
      Files.deleteIfExists(base.resolve("company.js")); //$NON-NLS-1$
      Files.deleteIfExists(base.resolve("company.css")); //$NON-NLS-1$
      Files.deleteIfExists(docs.resolve("index.html")); //$NON-NLS-1$
      Files.deleteIfExists(docs);
      Files.deleteIfExists(base);
    }
  }

  public void testJettyStaticResourceContextCollisionIsRejected() throws Exception
  {
    CDORestService service = activateService(new CDORestService(Collections.emptyMap()));
    CDORestJettyServer server = new CDORestJettyServer(service, "127.0.0.1", 0, "/cdo", false); //$NON-NLS-1$ //$NON-NLS-2$
    server.addStaticResource(new StaticResourceMapping("/cdo", ".")); //$NON-NLS-1$ //$NON-NLS-2$

    try
    {
      server.start();
      fail("A static context must not collide with the REST context"); //$NON-NLS-1$
    }
    catch (IllegalArgumentException expected)
    {
      assertTrue(expected.getMessage().contains("conflicting")); //$NON-NLS-1$
    }
    finally
    {
      server.close();
    }
  }

  public void testDiscoveryAndCapabilities() throws Exception
  {
    CDORestConfiguration configuration = new CDORestConfiguration();
    configuration.setDefaultCollectionLimit(CDORestConfiguration.UNLIMITED);
    configuration.setMaxCollectionLimit(9);
    CDORestService service = activateService(new CDORestService(Collections.emptyMap(), configuration));

    TestResponse discovery = invoke(service, "GET", "/.well-known/cdo-rest", null, null);
    assertEquals(200, discovery.status);
    Map<String, Object> discoveryDocument = RestJSONTestUtil.readDocument(discovery.body());
    assertEquals("1.1.0", discoveryDocument.get("preferredVersion")); //$NON-NLS-1$
    Map<?, ?> discoveryCapabilities = (Map<?, ?>)discoveryDocument.get("capabilities"); //$NON-NLS-1$
    assertEquals("/api/cdo/v1/capabilities", discoveryCapabilities.get("effectiveLimits")); //$NON-NLS-1$
    assertEquals(Boolean.TRUE, discoveryCapabilities.get("authentication")); //$NON-NLS-1$
    assertEquals(Boolean.TRUE, discoveryCapabilities.get("authorization")); //$NON-NLS-1$
    assertEquals(Boolean.FALSE, discoveryCapabilities.get("historicalRead")); //$NON-NLS-1$
    assertFalse(discoveryDocument.containsKey("status")); //$NON-NLS-1$
    assertFalse(discoveryDocument.containsKey("experimental")); //$NON-NLS-1$

    TestResponse openAPI = invoke(service, "GET", "/api/cdo/v1/openapi.json", null, null); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(200, openAPI.status);
    Map<String, Object> openAPIDocument = RestJSONTestUtil.readDocument(openAPI.body());
    assertFalse(RestJSONTestUtil.containsField(openAPIDocument, "experimental")); //$NON-NLS-1$
    assertFalse(RestJSONTestUtil.containsValue(openAPIDocument, "experimental")); //$NON-NLS-1$
    Map<?, ?> components = (Map<?, ?>)openAPIDocument.get("components"); //$NON-NLS-1$
    Map<?, ?> schemas = (Map<?, ?>)components.get("schemas"); //$NON-NLS-1$
    Map<?, ?> capabilitiesSchema = (Map<?, ?>)schemas.get("Capabilities"); //$NON-NLS-1$
    Map<?, ?> capabilityProperties = (Map<?, ?>)capabilitiesSchema.get("properties"); //$NON-NLS-1$
    Map<?, ?> historicalRead = (Map<?, ?>)capabilityProperties.get("historicalRead"); //$NON-NLS-1$
    assertEquals(List.of("boolean", "null"), historicalRead.get("type")); //$NON-NLS-1$

    TestResponse capabilities = invoke(service, "GET", "/api/cdo/v1/capabilities", null, null);
    assertEquals(200, capabilities.status);
    Map<String, Object> capabilitiesDocument = RestJSONTestUtil.readDocument(capabilities.body());
    assertFalse(capabilitiesDocument.containsKey("experimental")); //$NON-NLS-1$
    assertEquals(Boolean.TRUE, capabilitiesDocument.get("resourceCreation")); //$NON-NLS-1$
    assertEquals(Boolean.TRUE, capabilitiesDocument.get("containedSubgraphDeletion")); //$NON-NLS-1$
    assertEquals(Boolean.TRUE, capabilitiesDocument.get("authentication")); //$NON-NLS-1$
    assertEquals(Boolean.TRUE, capabilitiesDocument.get("authorization")); //$NON-NLS-1$
    Map<?, ?> limits = (Map<?, ?>)capabilitiesDocument.get("limits"); //$NON-NLS-1$
    assertEquals(1_048_576, limits.get("maxRequestBytes")); //$NON-NLS-1$
    assertEquals(1_000, limits.get("maxOperations")); //$NON-NLS-1$
    assertEquals(9, limits.get("defaultCollectionLimit")); //$NON-NLS-1$
    assertEquals(9, limits.get("maxCollectionLimit")); //$NON-NLS-1$
    assertEquals(Boolean.TRUE, capabilitiesDocument.get("repositoryEnumeration")); //$NON-NLS-1$
    assertEquals(Boolean.TRUE, capabilitiesDocument.get("largeObjectTransfers")); //$NON-NLS-1$
    Map<?, ?> queries = (Map<?, ?>)capabilitiesDocument.get("queries"); //$NON-NLS-1$
    assertEquals(Map.of("resources", true, "instances", true, "xrefs", true), queries); //$NON-NLS-1$
    assertEquals(Boolean.FALSE, capabilitiesDocument.get("historicalRead")); //$NON-NLS-1$
    assertFalse(capabilitiesDocument.containsKey("trustedAccess")); //$NON-NLS-1$
  }

  public void testConfigurationOverridesAndHeaderMetadata() throws Exception
  {
    CDORestConfiguration configuration = new CDORestConfiguration();
    configuration.setMaxOperations(7);
    configuration.setMaxPathLength(CDORestConfiguration.UNLIMITED);
    configuration.setMaxQueryLength(CDORestConfiguration.UNLIMITED);
    configuration.setMaxQueryParameters(CDORestConfiguration.UNLIMITED);
    configuration.setMaxGraphObjects(CDORestConfiguration.UNLIMITED);
    CDORestService service = activateService(new CDORestService(Collections.emptyMap(), configuration));
    CDORestConfiguration otherConfiguration = new CDORestConfiguration();
    otherConfiguration.setMaxOperations(3);
    CDORestService otherService = activateService(new CDORestService(Collections.emptyMap(), otherConfiguration));

    configuration.setMaxOperations(99);

    TestResponse capabilities = invoke(service, "GET", "/api/cdo/v1/capabilities", null, null);
    assertEquals(200, capabilities.status);
    Map<String, Object> capabilitiesDocument = RestJSONTestUtil.readDocument(capabilities.body());
    Map<?, ?> limits = (Map<?, ?>)capabilitiesDocument.get("limits"); //$NON-NLS-1$
    assertEquals(7, limits.get("maxOperations")); //$NON-NLS-1$
    assertEquals(-1, limits.get("maxPathLength")); //$NON-NLS-1$
    assertEquals(-1, limits.get("maxGraphObjects")); //$NON-NLS-1$

    TestResponse otherCapabilities = invoke(otherService, "GET", "/api/cdo/v1/capabilities", null, null);
    assertEquals(200, otherCapabilities.status);
    Map<String, Object> otherCapabilitiesDocument = RestJSONTestUtil.readDocument(otherCapabilities.body());
    Map<?, ?> otherLimits = (Map<?, ?>)otherCapabilitiesDocument.get("limits"); //$NON-NLS-1$
    assertEquals(3, otherLimits.get("maxOperations")); //$NON-NLS-1$

    TestResponse unlimitedPath = invoke(service, "GET", "/" + "x".repeat(8192), null, null);
    assertEquals(404, unlimitedPath.status);

    TestResponse unlimitedQuery = invoke(service, "GET", "/api/cdo/v1/capabilities", "x=" + "y".repeat(16_384), null);
    assertEquals(400, unlimitedQuery.status);
    assertTrue(unlimitedQuery.body().contains("unknown-parameter")); //$NON-NLS-1$

    CDORestRequest request = new CDORestRequest("GET", "/", null, null, null, Map.of("X-Token", List.of("one", "two")));
    assertEquals(List.of("one", "two"), request.getHeaderValues("x-token")); //$NON-NLS-1$

    try
    {
      request.getHeaders().get("X-Token").add("three"); //$NON-NLS-1$
      fail("Request header metadata must be immutable"); //$NON-NLS-1$
    }
    catch (UnsupportedOperationException expected)
    {
    }
  }

  public void testMutableConfigurationCopyAndValidation()
  {
    CDORestConfiguration configuration = new CDORestConfiguration();
    configuration.setDefaultCollectionLimit(20);
    configuration.setMaxCollectionLimit(9);
    configuration.setMaxContainmentDepth(0);
    configuration.setMaxCollectionOffset(0);
    assertEquals(9, configuration.getDefaultCollectionLimit());

    configuration.setDefaultCollectionLimit(CDORestConfiguration.UNLIMITED);
    assertEquals(9, configuration.getDefaultCollectionLimit());
    configuration.setMaxCollectionLimit(CDORestConfiguration.UNLIMITED);
    assertEquals(CDORestConfiguration.UNLIMITED, configuration.getDefaultCollectionLimit());
    configuration.setDefaultCollectionLimit(20);
    configuration.setMaxCollectionLimit(9);

    CDORestConfiguration copy = new CDORestConfiguration(configuration);
    configuration.setMaxCollectionLimit(CDORestConfiguration.UNLIMITED);
    configuration.setDefaultCollectionLimit(30);
    assertEquals(9, copy.getMaxCollectionLimit());
    assertEquals(9, copy.getDefaultCollectionLimit());

    CDORestConfiguration equalCopy = new CDORestConfiguration(copy);
    assertEquals(copy, equalCopy);
    assertEquals(copy.hashCode(), equalCopy.hashCode());

    CDORestConfiguration sameEffectiveDefault = new CDORestConfiguration(copy);
    sameEffectiveDefault.setDefaultCollectionLimit(copy.getDefaultCollectionLimit());
    assertFalse(copy.equals(sameEffectiveDefault));

    try
    {
      configuration.setMaxOperations(0);
      fail("A positive operation limit or UNLIMITED is required"); //$NON-NLS-1$
    }
    catch (IllegalArgumentException expected)
    {
    }

    try
    {
      configuration.setRevisionReferenceChunk(0);
      fail("A positive reference chunk or CDORevision.UNCHUNKED is required"); //$NON-NLS-1$
    }
    catch (IllegalArgumentException expected)
    {
    }
  }

  public void testProblemDetailsForUnsupportedVersionAndRepositoryEnumeration() throws Exception
  {
    CDORestService service = activateService(new CDORestService(Collections.emptyMap()));

    TestResponse unsupportedVersion = invoke(service, "GET", "/api/cdo/v2/capabilities", null, null);
    assertEquals(406, unsupportedVersion.status);
    assertEquals("application/problem+json; charset=utf-8", unsupportedVersion.headers.get("Content-Type")); //$NON-NLS-1$
    assertTrue(unsupportedVersion.body().contains("unsupported-version")); //$NON-NLS-1$

    TestResponse repositories = invoke(service, "GET", "/api/cdo/v1/repositories", null, null);
    assertEquals(200, repositories.status);
    assertEquals(List.of(), RestJSONTestUtil.readDocument(repositories.body()).get("repositories")); //$NON-NLS-1$
  }

  public void testUnknownRepositoryAndInvalidQuery() throws Exception
  {
    CDORestService service = activateService(new CDORestService(Collections.emptyMap()));

    TestResponse unknownRepository = invoke(service, "GET", "/api/cdo/v1/repositories/missing/resources", null, null);
    assertEquals(404, unknownRepository.status);
    assertTrue(unknownRepository.body().contains("unknown-repository")); //$NON-NLS-1$

    TestResponse invalidQuery = invoke(service, "GET", "/api/cdo/v1/repositories", "unexpected=true", null);
    assertEquals(400, invalidQuery.status);
    assertTrue(invalidQuery.body().contains("unknown-parameter")); //$NON-NLS-1$

    TestResponse invalidEncoding = invoke(service, "GET", "/api/cdo/v1/repositories", "name=%xx", null);
    assertEquals(400, invalidEncoding.status);
    assertTrue(invalidEncoding.body().contains("invalid-query")); //$NON-NLS-1$

    TestResponse unsupportedMethod = invoke(service, "POST", "/api/cdo/v1/capabilities", null, null);
    assertEquals(405, unsupportedMethod.status);

    TestResponse commitMethod = invoke(service, "PUT", "/api/cdo/v1/repositories/missing/commits", null, null);
    assertEquals(404, commitMethod.status);
  }

  public void testOpenAPISpecificationIsServed() throws Exception
  {
    CDORestService service = activateService(new CDORestService(Collections.emptyMap()));
    TestResponse response = invoke(service, "GET", "/api/cdo/v1/openapi.json", null, null);

    assertEquals(200, response.status);
    assertTrue(response.headers.get("Content-Type").startsWith("application/vnd.oai.openapi+json")); //$NON-NLS-1$
    Map<String, Object> openAPIDocument = RestJSONTestUtil.readDocument(response.body());
    assertEquals("3.1.0", openAPIDocument.get("openapi")); //$NON-NLS-1$ //$NON-NLS-2$
    assertTrue(((Map<?, ?>)openAPIDocument.get("paths")).containsKey("/api/cdo/v1/repositories/{repository}/objects/{objectId}")); //$NON-NLS-1$ //$NON-NLS-2$
    assertTrue(openAPIDocument.containsKey("x-cdo-repository-authentication")); //$NON-NLS-1$
    assertTrue(((Map<?, ?>)openAPIDocument.get("components")).containsKey("securitySchemes")); //$NON-NLS-1$ //$NON-NLS-2$
    assertFalse(openAPIDocument.containsKey("security")); //$NON-NLS-1$
  }

  public void testRepositoryAuthenticationIsPerRequestAndDoesNotProtectDiscovery() throws Exception
  {
    IRepository repository = new RepositoryFactory().createRepository();
    AtomicInteger authenticationCalls = new AtomicInteger();
    CDORestAuthenticator authenticator = new CDORestAuthenticator()
    {
      @Override
      public String authenticate(CDORestRequest request, IRepository addressedRepository)
      {
        authenticationCalls.incrementAndGet();
        List<String> authorization = request.getHeaderValues("Authorization"); //$NON-NLS-1$
        String credential = authorization.isEmpty() ? null : authorization.get(0);
        if ("Bearer accept".equals(credential)) //$NON-NLS-1$
        {
          return "alice"; //$NON-NLS-1$
        }

        if ("Bearer system".equals(credential)) //$NON-NLS-1$
        {
          return IRepository.SYSTEM_USER_ID;
        }

        if ("Bearer null".equals(credential)) //$NON-NLS-1$
        {
          return null;
        }

        if ("Bearer empty".equals(credential)) //$NON-NLS-1$
        {
          return ""; //$NON-NLS-1$
        }

        throw new CDORestAuthenticationException("Credential never-disclose-rest-secret is invalid.", "Bearer"); //$NON-NLS-1$
      }

      @Override
      public String getOpenAPISecuritySchemeName()
      {
        return "TestBearer"; //$NON-NLS-1$
      }

      @Override
      public Map<String, Object> getOpenAPISecurityScheme()
      {
        return Map.of("type", "http", "scheme", "bearer", "flows", new Object()); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
      }
    };

    CDORestService service = activateService(new CDORestService(new TestRepositoryProvider(repository, authenticator)));
    TestResponse discovery = invoke(service, "GET", "/.well-known/cdo-rest", null, null); //$NON-NLS-1$
    assertEquals(200, discovery.status);
    assertEquals(0, authenticationCalls.get());

    TestResponse rejected = invoke(service, "GET", "/api/cdo/v1/repositories/test/unknown", null, null); //$NON-NLS-1$
    assertEquals("Unexpected unauthenticated response: " + rejected.body(), 401, rejected.status); //$NON-NLS-1$
    assertEquals("Bearer", rejected.headers.get("WWW-Authenticate")); //$NON-NLS-1$
    assertFalse(rejected.body().contains("never-disclose-rest-secret")); //$NON-NLS-1$
    assertEquals(1, authenticationCalls.get());

    TestResponse accepted = invoke(service, "GET", "/api/cdo/v1/repositories/test/unknown", null, null, Map.of("Authorization", List.of("Bearer accept"))); //$NON-NLS-3$ //$NON-NLS-4$
    assertEquals(404, accepted.status);
    assertEquals(2, authenticationCalls.get());

    TestResponse repositoryInfo = invoke(service, "GET", "/api/cdo/v1/repositories/test", null, null, Map.of("Authorization", List.of("Bearer accept")));
    assertEquals(503, repositoryInfo.status);
    assertEquals("repository-unavailable", RestJSONTestUtil.readDocument(repositoryInfo.body()).get("code")); //$NON-NLS-1$
    assertEquals(3, authenticationCalls.get());

    TestResponse systemIdentity = invoke(service, "GET", "/api/cdo/v1/repositories/test/unknown", null, null,
        Map.of("Authorization", List.of("Bearer system"))); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(401, systemIdentity.status);

    TestResponse nullIdentity = invoke(service, "GET", "/api/cdo/v1/repositories/test/unknown", null, null, Map.of("Authorization", List.of("Bearer null"))); //$NON-NLS-3$ //$NON-NLS-4$
    assertEquals(401, nullIdentity.status);

    TestResponse emptyIdentity = invoke(service, "GET", "/api/cdo/v1/repositories/test/unknown", null, null, Map.of("Authorization", List.of("Bearer empty"))); //$NON-NLS-3$ //$NON-NLS-4$
    assertEquals(401, emptyIdentity.status);
    assertEquals(6, authenticationCalls.get());

    TestResponse openAPI = invoke(service, "GET", "/api/cdo/v1/openapi.json", null, null); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(200, openAPI.status);
    assertEquals(6, authenticationCalls.get());
    Map<String, Object> openAPIDocument = RestJSONTestUtil.readDocument(openAPI.body());
    Map<?, ?> repositoryAuthentication = (Map<?, ?>)openAPIDocument.get("x-cdo-repository-authentication"); //$NON-NLS-1$
    Map<?, ?> testAuthentication = (Map<?, ?>)repositoryAuthentication.get("test"); //$NON-NLS-1$
    assertEquals(Boolean.TRUE, testAuthentication.get("authenticationConfigured")); //$NON-NLS-1$
    assertEquals("TestBearer", testAuthentication.get("securitySchemeName")); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals("bearer", ((Map<?, ?>)testAuthentication.get("securityScheme")).get("scheme")); //$NON-NLS-1$ //$NON-NLS-2$
    assertFalse(testAuthentication.containsKey("flows")); //$NON-NLS-1$
    assertFalse(RestJSONTestUtil.containsValue(openAPIDocument, "never-disclose-rest-secret")); //$NON-NLS-1$
  }

  public void testBuiltInBearerAndServletPrincipalAuthenticators() throws Exception
  {
    IManagedContainer container = ContainerUtil.createInitializedContainer();
    Tree.Builder config = Tree.builder().setName("authenticator"); //$NON-NLS-1$
    config.addChild(child -> child.setName("token").setAttribute("value", "first-token").setAttribute("userID", "alice")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    config.addChild(child -> child.setName("token").setAttribute("value", "second-token").setAttribute("userID", "alice")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    config.addChild(child -> child.setName("token").setAttribute("value", "third-token").setAttribute("userID", "bob")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    StaticBearerTokenAuthenticator bearer = new StaticBearerTokenAuthenticator(container, config.build());

    try
    {
      LifecycleUtil.activate(bearer);
      assertEquals("alice", bearer.authenticate(requestWithHeaders(Map.of("Authorization", List.of("Bearer first-token"))), null)); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals("alice", bearer.authenticate(requestWithHeaders(Map.of("Authorization", List.of("Bearer second-token"))), null)); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals("bob", bearer.authenticate(requestWithHeaders(Map.of("Authorization", List.of("Bearer third-token"))), null)); //$NON-NLS-1$ //$NON-NLS-2$
      assertAuthenticationFailure(() -> bearer.authenticate(requestWithHeaders(Map.of()), null), "Bearer"); //$NON-NLS-1$
      assertAuthenticationFailure(() -> bearer.authenticate(requestWithHeaders(Map.of("Authorization", List.of("Basic first-token"))), null), "Bearer"); //$NON-NLS-1$ //$NON-NLS-2$
      assertAuthenticationFailure(() -> bearer.authenticate(requestWithHeaders(Map.of("Authorization", List.of("Bearer unknown"))), null), "Bearer"); //$NON-NLS-1$ //$NON-NLS-2$

      Tree.Builder ambiguousConfig = Tree.builder().setName("authenticator"); //$NON-NLS-1$
      ambiguousConfig.addChild(child -> child.setName("token").setAttribute("value", "ambiguous-token").setAttribute("userID", "alice")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
      ambiguousConfig.addChild(child -> child.setName("token").setAttribute("value", "ambiguous-token").setAttribute("userID", "bob")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
      StaticBearerTokenAuthenticator ambiguousBearer = new StaticBearerTokenAuthenticator(container, ambiguousConfig.build());
      try
      {
        LifecycleUtil.activate(ambiguousBearer);
        fail("One bearer token cannot identify multiple users"); //$NON-NLS-1$
      }
      catch (IllegalArgumentException expected)
      {
        assertFalse(expected.getMessage().contains("ambiguous-token")); //$NON-NLS-1$
      }
      finally
      {
        LifecycleUtil.deactivate(ambiguousBearer);
      }
    }
    finally
    {
      LifecycleUtil.deactivate(bearer);
      LifecycleUtil.deactivate(container);
    }

    ServletPrincipalAuthenticator principalAuthenticator = new ServletPrincipalAuthenticator();
    Principal principal = () -> "exact-case-user"; //$NON-NLS-1$
    assertEquals("exact-case-user", principalAuthenticator.authenticate(requestWithPrincipal(principal), null)); //$NON-NLS-1$
    assertAuthenticationFailure(() -> principalAuthenticator.authenticate(requestWithHeaders(Map.of("X-User-ID", List.of("spoofed"))), null), null); //$NON-NLS-1$
  }

  public void testSerializationFailureDoesNotAppendProblemDetails() throws Exception
  {
    CDORestService service = activateService(new CDORestService(Collections.emptyMap()));
    FailingBufferedResponse response = new FailingBufferedResponse();

    try
    {
      service.service(new CDORestRequest("GET", "/", null, null, null), response); //$NON-NLS-1$
      fail("The simulated output failure must propagate"); //$NON-NLS-1$
    }
    catch (IOException expected)
    {
      assertTrue(expected.getMessage().contains("committed")); //$NON-NLS-1$
    }

    assertTrue(response.body().startsWith("{")); //$NON-NLS-1$
    assertFalse(response.body().contains("application/problem")); //$NON-NLS-1$
  }

  public void testStandaloneJettyUsesConfiguredMountAndStops() throws Exception
  {
    CDORestService service = activateService(new CDORestService(Collections.emptyMap()));
    CDORestJettyServer server = new CDORestJettyServer(service, "127.0.0.1", 0, "/mounted/cdo", false); //$NON-NLS-1$
    try
    {
      server.start();
      assertTrue(server.isStarted());
      URI uri = URI.create("http://127.0.0.1:" + server.getLocalPort() + "/mounted/cdo/.well-known/cdo-rest"); //$NON-NLS-1$
      HttpRequest request = HttpRequest.newBuilder(uri).GET().build();
      HttpResponse<String> response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
      assertEquals(200, response.statusCode());
      assertTrue(response.body().contains("Eclipse CDO REST API")); //$NON-NLS-1$

      URI encodedSlashURI = URI.create("http://127.0.0.1:" + server.getLocalPort() + "/mounted/cdo/api/cdo/v1/repositories/missing%2fresources"); //$NON-NLS-1$
      HttpRequest encodedSlashRequest = HttpRequest.newBuilder(encodedSlashURI).GET().build();
      HttpResponse<String> encodedSlashResponse = HttpClient.newHttpClient().send(encodedSlashRequest, HttpResponse.BodyHandlers.ofString());
      assertEquals(400, encodedSlashResponse.statusCode());
    }
    finally
    {
      server.close();
    }

    assertFalse(server.isStarted());
  }

  public void testCustomerOwnedJettyHandlerAndServletAdaptersHaveEquivalentResponses() throws Exception
  {
    CDORestService service = activateService(new CDORestService(Collections.emptyMap()));
    HttpResponse<String> jettyDiscovery;
    HttpResponse<String> jettyError;

    Server jettyServer = new Server();
    ServerConnector jettyConnector = new ServerConnector(jettyServer);
    jettyConnector.setHost("127.0.0.1"); //$NON-NLS-1$
    jettyConnector.setPort(0);
    jettyServer.addConnector(jettyConnector);
    ContextHandler jettyContext = new ContextHandler("/native"); //$NON-NLS-1$
    jettyContext.setHandler(new CDORestJettyHandler(service));
    jettyServer.setHandler(jettyContext);
    try
    {
      jettyServer.start();
      jettyDiscovery = send(jettyConnector, "/native/.well-known/cdo-rest"); //$NON-NLS-1$
      jettyError = send(jettyConnector, "/native/api/cdo/v2/capabilities"); //$NON-NLS-1$
      assertEquals(200, jettyDiscovery.statusCode());
      assertEquals(406, jettyError.statusCode());
    }
    finally
    {
      try
      {
        jettyServer.stop();
      }
      finally
      {
        jettyServer.destroy();
      }
    }

    HttpResponse<String> servletDiscovery;
    HttpResponse<String> servletError;
    Server servletServer = new Server();
    ServerConnector servletConnector = new ServerConnector(servletServer);
    servletConnector.setHost("127.0.0.1"); //$NON-NLS-1$
    servletConnector.setPort(0);
    servletServer.addConnector(servletConnector);
    ServletContextHandler servletContext = new ServletContextHandler();
    servletContext.setContextPath("/servlet"); //$NON-NLS-1$
    servletContext.addServlet(new ServletHolder(new CDORestServlet(service)), "/*"); //$NON-NLS-1$
    servletServer.setHandler(servletContext);
    try
    {
      servletServer.start();
      servletDiscovery = send(servletConnector, "/servlet/.well-known/cdo-rest"); //$NON-NLS-1$
      servletError = send(servletConnector, "/servlet/api/cdo/v2/capabilities"); //$NON-NLS-1$
      assertEquals(200, servletDiscovery.statusCode());
      assertEquals(406, servletError.statusCode());
    }
    finally
    {
      try
      {
        servletServer.stop();
      }
      finally
      {
        servletServer.destroy();
      }
    }

    assertEquals(jettyDiscovery.statusCode(), servletDiscovery.statusCode());
    assertEquals(normalizeContentType(jettyDiscovery), normalizeContentType(servletDiscovery));
    assertEquals(jettyDiscovery.body(), servletDiscovery.body());
    assertEquals(jettyError.statusCode(), servletError.statusCode());
    assertEquals(normalizeContentType(jettyError), normalizeContentType(servletError));
    assertEquals(jettyError.body(), servletError.body());
  }

  public void testServletAdapterPassesContainerPrincipalAndIgnoresIdentityHeaders() throws Exception
  {
    IRepository repository = new RepositoryFactory().createRepository();
    CDORestService service = activateService(new CDORestService(new TestRepositoryProvider(repository, new ServletPrincipalAuthenticator())));
    Server server = new Server();
    ServerConnector connector = new ServerConnector(server);
    connector.setHost("127.0.0.1"); //$NON-NLS-1$
    connector.setPort(0);
    server.addConnector(connector);

    ServletContextHandler context = new ServletContextHandler();
    context.setContextPath("/servlet"); //$NON-NLS-1$
    context.addFilter(new FilterHolder(new AuthenticatedPrincipalFilter()), "/trusted/*", EnumSet.of(DispatcherType.REQUEST)); //$NON-NLS-1$
    context.addServlet(new ServletHolder(new CDORestServlet(service)), "/trusted/*"); //$NON-NLS-1$
    context.addServlet(new ServletHolder(new CDORestServlet(service)), "/untrusted/*"); //$NON-NLS-1$
    server.setHandler(context);

    try
    {
      server.start();

      URI trustedURI = URI.create("http://127.0.0.1:" + connector.getLocalPort() + "/servlet/trusted/api/cdo/v1/repositories/test/unknown"); //$NON-NLS-1$
      HttpRequest trustedRequest = HttpRequest.newBuilder(trustedURI).GET().build();
      HttpResponse<String> trustedResponse = HttpClient.newHttpClient().send(trustedRequest, HttpResponse.BodyHandlers.ofString());
      assertEquals(404, trustedResponse.statusCode());

      URI untrustedURI = URI.create("http://127.0.0.1:" + connector.getLocalPort() + "/servlet/untrusted/api/cdo/v1/repositories/test/unknown"); //$NON-NLS-1$
      HttpRequest untrustedRequest = HttpRequest.newBuilder(untrustedURI).header("X-User-ID", "spoofed").GET().build(); //$NON-NLS-1$ //$NON-NLS-2$
      HttpResponse<String> untrustedResponse = HttpClient.newHttpClient().send(untrustedRequest, HttpResponse.BodyHandlers.ofString());
      assertEquals(401, untrustedResponse.statusCode());
    }
    finally
    {
      try
      {
        server.stop();
      }
      finally
      {
        server.destroy();
      }
    }
  }

  public void testInactiveServiceRejectsRequestsUntilActivated() throws Exception
  {
    CDORestService service = new CDORestService(Collections.emptyMap());
    TestResponse unavailable = invoke(service, "GET", "/.well-known/cdo-rest", null, null); //$NON-NLS-1$
    assertEquals(503, unavailable.status);
    assertTrue(unavailable.body().contains("service-unavailable")); //$NON-NLS-1$

    try
    {
      LifecycleUtil.activate(service);
      TestResponse active = invoke(service, "GET", "/.well-known/cdo-rest", null, null); //$NON-NLS-1$
      assertEquals(200, active.status);
    }
    finally
    {
      Exception failure = LifecycleUtil.deactivate(service);
      if (failure != null)
      {
        throw failure;
      }
    }
  }

  @Override
  protected void doTearDown() throws Exception
  {
    Exception failure = null;
    for (int i = activeServices.size() - 1; i >= 0; --i)
    {
      Exception serviceFailure = LifecycleUtil.deactivate(activeServices.get(i));
      if (serviceFailure != null)
      {
        if (failure == null)
        {
          failure = serviceFailure;
        }
        else
        {
          failure.addSuppressed(serviceFailure);
        }
      }
    }

    try
    {
      super.doTearDown();
    }
    catch (Exception ex)
    {
      if (failure == null)
      {
        failure = ex;
      }
      else
      {
        failure.addSuppressed(ex);
      }
    }

    if (failure != null)
    {
      throw failure;
    }
  }

  private CDORestService activateService(CDORestService service)
  {
    LifecycleUtil.activate(service);
    activeServices.add(service);
    return service;
  }

  private static HttpResponse<String> send(ServerConnector connector, String path) throws Exception
  {
    URI uri = URI.create("http://127.0.0.1:" + connector.getLocalPort() + path); //$NON-NLS-1$
    HttpRequest request = HttpRequest.newBuilder(uri).GET().build();
    return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
  }

  private static String normalizeContentType(HttpResponse<?> response)
  {
    return response.headers().firstValue("Content-Type").orElse("").replaceAll("\\s*;\\s*", ";").toLowerCase(Locale.ROOT); //$NON-NLS-1$ //$NON-NLS-2$
  }

  private static TestResponse invoke(CDORestService service, String method, String path, String query, String contentType) throws IOException
  {
    TestResponse response = new TestResponse();
    service.service(new CDORestRequest(method, path, query, contentType, null), response);
    return response;
  }

  private static TestResponse invoke(CDORestService service, String method, String path, String query, String contentType, Map<String, List<String>> headers)
      throws IOException
  {
    TestResponse response = new TestResponse();
    service.service(new CDORestRequest(method, path, query, contentType, null, headers), response);
    return response;
  }

  private static CDORestRequest requestWithHeaders(Map<String, List<String>> headers)
  {
    return new CDORestRequest("GET", "/", null, null, null, headers); //$NON-NLS-1$
  }

  private static CDORestRequest requestWithPrincipal(Principal principal)
  {
    return new CDORestRequest("GET", "/", null, null, null, Map.of(), principal); //$NON-NLS-1$
  }

  private static void assertAuthenticationFailure(Runnable authentication, String challenge)
  {
    try
    {
      authentication.run();
      fail("Invalid authentication must be rejected"); //$NON-NLS-1$
    }
    catch (CDORestAuthenticationException ex)
    {
      assertEquals(401, ex.getStatus());
      assertEquals(challenge, ex.getChallenge());
    }
  }

  /**
   * Captures status, headers, and body bytes for direct service-boundary checks.
   *
   * @author Eike Stepper
   */
  private static final class TestResponse implements CDORestResponse
  {
    private final ByteArrayOutputStream output = new ByteArrayOutputStream();

    private final Map<String, String> headers = new HashMap<>();

    private int status;

    public TestResponse()
    {
    }

    @Override
    public void setStatus(int status)
    {
      this.status = status;
    }

    @Override
    public void setHeader(String name, String value)
    {
      headers.put(name, value);
    }

    @Override
    public OutputStream getOutputStream()
    {
      return output;
    }

    @Override
    public boolean isCommitted()
    {
      return output.size() > 0;
    }

    private String body()
    {
      return new String(output.toByteArray(), StandardCharsets.UTF_8);
    }
  }

  /**
   * Simulates a buffered transport that has written response bytes without reporting them as committed.
   *
   * @author Eike Stepper
   */
  private static final class FailingBufferedResponse implements CDORestResponse
  {
    private final ByteArrayOutputStream output = new ByteArrayOutputStream();

    private final OutputStream failingOutput = new OutputStream()
    {
      private int acceptedBytes;

      @Override
      public void write(int value) throws IOException
      {
        if (acceptedBytes == 8)
        {
          throw new IllegalStateException("Simulated buffered transport failure"); //$NON-NLS-1$
        }

        output.write(value);
        ++acceptedBytes;
      }
    };

    public FailingBufferedResponse()
    {
    }

    @Override
    public void setStatus(int status)
    {
    }

    @Override
    public void setHeader(String name, String value)
    {
    }

    @Override
    public OutputStream getOutputStream()
    {
      return failingOutput;
    }

    @Override
    public boolean isCommitted()
    {
      return false;
    }

    private String body()
    {
      return new String(output.toByteArray(), StandardCharsets.UTF_8);
    }
  }

  /**
   * Provides one repository and its configured REST authenticator for service-boundary tests.
   *
   * @author Eike Stepper
   */
  private static final class TestRepositoryProvider implements CDORestRepositoryProvider
  {
    private final IRepository repository;

    private final CDORestAuthenticator authenticator;

    public TestRepositoryProvider(IRepository repository, CDORestAuthenticator authenticator)
    {
      this.repository = repository;
      this.authenticator = authenticator;
    }

    @Override
    public IRepository getRepository(String name)
    {
      return "test".equals(name) ? repository : null; //$NON-NLS-1$
    }

    @Override
    public Set<String> getRepositoryNames()
    {
      return Set.of("test"); //$NON-NLS-1$
    }

    @Override
    public CDORestAuthenticator getAuthenticator(String alias)
    {
      return "test".equals(alias) ? authenticator : null; //$NON-NLS-1$
    }

    @Override
    public long getUserIDRetentionTimeout(String alias)
    {
      return -1;
    }
  }

  /**
   * Supplies the principal that a trusted servlet authentication integration places on the request.
   *
   * @author Eike Stepper
   */
  private static final class AuthenticatedPrincipalFilter implements Filter
  {
    @Override
    public void init(FilterConfig filterConfig)
    {
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain) throws IOException, ServletException
    {
      HttpServletRequest authenticatedRequest = new HttpServletRequestWrapper((HttpServletRequest)request)
      {
        @Override
        public Principal getUserPrincipal()
        {
          return () -> "servlet-user"; //$NON-NLS-1$
        }
      };

      chain.doFilter(authenticatedRequest, response);
    }

    @Override
    public void destroy()
    {
    }
  }
}
