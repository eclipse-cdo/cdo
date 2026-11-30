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

import org.eclipse.emf.cdo.server.rest.CDORestConfiguration;
import org.eclipse.emf.cdo.server.rest.CDORestRequest;
import org.eclipse.emf.cdo.server.rest.CDORestResponse;
import org.eclipse.emf.cdo.server.rest.CDORestService;
import org.eclipse.emf.cdo.server.rest.jetty.CDORestJettyHandler;
import org.eclipse.emf.cdo.server.rest.jetty.CDORestJettyServer;
import org.eclipse.emf.cdo.server.rest.servlet.jakarta.CDORestServlet;
import org.eclipse.emf.cdo.tests.config.impl.PlainTest;

import org.eclipse.net4j.util.lifecycle.LifecycleUtil;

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
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Exercises REST discovery, error handling, and the real standalone Jetty/Servlet transport without repository or model
 * configuration.
 *
 * @author Eike Stepper
 */
public class CDORestServiceTest extends PlainTest
{
  private final List<CDORestService> activeServices = new ArrayList<>();

  public void testDiscoveryAndCapabilities() throws Exception
  {
    CDORestConfiguration configuration = new CDORestConfiguration();
    configuration.setDefaultCollectionLimit(CDORestConfiguration.UNLIMITED);
    configuration.setMaxCollectionLimit(9);
    CDORestService service = activateService(new CDORestService(Collections.emptyMap(), configuration));

    TestResponse discovery = invoke(service, "GET", "/.well-known/cdo-rest", null, null);
    assertEquals(200, discovery.status);
    assertTrue(discovery.body().contains("\"preferredVersion\":\"1.0.0\"")); //$NON-NLS-1$
    assertTrue(discovery.body().contains("\"effectiveLimits\":\"/api/cdo/v1/capabilities\"")); //$NON-NLS-1$
    assertTrue(discovery.body().contains("\"authentication\":false")); //$NON-NLS-1$
    assertTrue(discovery.body().contains("\"authorization\":false")); //$NON-NLS-1$
    assertFalse(discovery.body().contains("\"status\"")); //$NON-NLS-1$
    assertFalse(discovery.body().contains("\"experimental\"")); //$NON-NLS-1$

    TestResponse openAPI = invoke(service, "GET", "/api/cdo/v1/openapi.json", null, null); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(200, openAPI.status);
    assertFalse(openAPI.body().contains("\"experimental\"")); //$NON-NLS-1$
    assertFalse(openAPI.body().contains("\"const\": \"experimental\"")); //$NON-NLS-1$

    TestResponse capabilities = invoke(service, "GET", "/api/cdo/v1/capabilities", null, null);
    assertEquals(200, capabilities.status);
    assertFalse(capabilities.body().contains("\"experimental\"")); //$NON-NLS-1$
    assertTrue(capabilities.body().contains("\"resourceCreation\":true")); //$NON-NLS-1$
    assertTrue(capabilities.body().contains("\"containedSubgraphDeletion\":true")); //$NON-NLS-1$
    assertTrue(capabilities.body().contains("\"authentication\":false")); //$NON-NLS-1$
    assertTrue(capabilities.body().contains("\"authorization\":false")); //$NON-NLS-1$
    assertTrue(capabilities.body().contains("\"limits\":{\"maxRequestBytes\":1048576")); //$NON-NLS-1$
    assertTrue(capabilities.body().contains("\"maxOperations\":1000")); //$NON-NLS-1$
    assertTrue(capabilities.body().contains("\"defaultCollectionLimit\":9")); //$NON-NLS-1$
    assertTrue(capabilities.body().contains("\"maxCollectionLimit\":9")); //$NON-NLS-1$
    assertTrue(capabilities.body().contains("\"repositoryEnumeration\":true")); //$NON-NLS-1$
    assertFalse(capabilities.body().contains("trustedAccess")); //$NON-NLS-1$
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
    assertTrue(capabilities.body().contains("\"limits\":{")); //$NON-NLS-1$
    assertTrue(capabilities.body().contains("\"maxOperations\":7")); //$NON-NLS-1$
    assertTrue(capabilities.body().contains("\"maxPathLength\":-1")); //$NON-NLS-1$
    assertTrue(capabilities.body().contains("\"maxGraphObjects\":-1")); //$NON-NLS-1$

    TestResponse otherCapabilities = invoke(otherService, "GET", "/api/cdo/v1/capabilities", null, null);
    assertEquals(200, otherCapabilities.status);
    assertTrue(otherCapabilities.body().contains("\"maxOperations\":3")); //$NON-NLS-1$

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
    assertTrue(repositories.body().contains("\"repositories\":[]")); //$NON-NLS-1$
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
    assertTrue(response.body().matches("(?s).*\"openapi\"\\s*:\\s*\"3\\.1\\.0\".*")); //$NON-NLS-1$
    assertTrue(response.body().contains("/api/cdo/v1/repositories/{repository}/objects/{objectId}")); //$NON-NLS-1$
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
}
