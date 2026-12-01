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
package org.eclipse.emf.cdo.server.spi.rest;

import org.eclipse.emf.cdo.server.IRepository;
import org.eclipse.emf.cdo.server.rest.CDORestAuthenticationException;
import org.eclipse.emf.cdo.server.rest.CDORestAuthenticator;
import org.eclipse.emf.cdo.server.rest.CDORestRequest;

import org.eclipse.net4j.util.StringUtil;
import org.eclipse.net4j.util.collection.Tree;
import org.eclipse.net4j.util.container.IManagedContainer;
import org.eclipse.net4j.util.lifecycle.Lifecycle;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Authenticates opaque bearer tokens against an immutable mapping configured for one repository exposure.
 * <p>
 * Runtime validation stores only SHA-256 token digests and compares them with {@link MessageDigest#isEqual(byte[], byte[])}.
 * Raw token strings are discarded when the authenticator is first activated. Tokens are operator-provided; this class
 * does not issue, rotate, refresh, or manage credentials.
 *
 * @author Eike Stepper
 */
public final class StaticBearerTokenAuthenticator extends Lifecycle implements CDORestAuthenticator
{
  /**
   * Managed-container product group for REST request authenticators.
   */
  public static final String PRODUCT_GROUP = "org.eclipse.emf.cdo.server.rest.authenticators"; //$NON-NLS-1$

  /**
   * Annotation-factory type for static bearer-token mappings.
   */
  public static final String FACTORY_TYPE = "bearer"; //$NON-NLS-1$

  private List<TokenMapping> pendingMappings = new ArrayList<>();

  private volatile List<TokenDigest> tokenDigests = List.of();

  /**
   * Creates an authenticator from a repository exposure tree. Each {@code token} child must define a {@code value} and
   * a {@code userID}; both values support the existing CDO container string-conversion facilities.
   *
   * @param container the managed container used for string conversion
   * @param config the authenticator's XML tree
   * @throws IllegalArgumentException if any token mapping is incomplete or empty
   * @throws NullPointerException if the container or configuration is {@code null}
   */
  public StaticBearerTokenAuthenticator(IManagedContainer container, Tree config)
  {
    Objects.requireNonNull(container, "container"); //$NON-NLS-1$
    Objects.requireNonNull(config, "config"); //$NON-NLS-1$

    for (Tree tokenConfig : config.children("token")) //$NON-NLS-1$
    {
      String token = convert(container, tokenConfig.attribute("value")); //$NON-NLS-1$
      String userID = convert(container, tokenConfig.attribute("userID")); //$NON-NLS-1$

      if (token == null || token.isEmpty() || userID == null || userID.isEmpty())
      {
        throw new IllegalArgumentException("Each bearer token mapping requires a non-empty value and userID"); //$NON-NLS-1$
      }

      pendingMappings.add(new TokenMapping(token, userID));
    }
  }

  @Override
  public String authenticate(CDORestRequest request, IRepository repository)
  {
    List<String> values = request.getHeaderValues("Authorization"); //$NON-NLS-1$
    if (values.size() != 1)
    {
      throw authenticationFailure();
    }

    String authorization = values.get(0);
    if (authorization.length() <= 7 || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)) //$NON-NLS-1$
    {
      throw authenticationFailure();
    }

    String token = authorization.substring(7);
    if (token.isEmpty() || token.indexOf(' ') >= 0 || token.indexOf('\t') >= 0)
    {
      throw authenticationFailure();
    }

    byte[] suppliedDigest = digest(token);
    String userID = null;
    for (TokenDigest tokenDigest : tokenDigests)
    {
      boolean matches = MessageDigest.isEqual(suppliedDigest, tokenDigest.digest);
      if (matches)
      {
        userID = tokenDigest.userID;
      }
    }

    if (userID == null)
    {
      throw authenticationFailure();
    }

    return userID;
  }

  @Override
  public String getChallenge()
  {
    return "Bearer"; //$NON-NLS-1$
  }

  @Override
  public String getOpenAPISecuritySchemeName()
  {
    return "BearerAuth"; //$NON-NLS-1$
  }

  @Override
  public Map<String, Object> getOpenAPISecurityScheme()
  {
    return Map.of("type", "http", "scheme", "bearer"); //$NON-NLS-1$ //$NON-NLS-2$
  }

  @Override
  protected void doBeforeActivate() throws Exception
  {
    if (tokenDigests.isEmpty() && (pendingMappings == null || pendingMappings.isEmpty()))
    {
      throw new IllegalStateException("At least one bearer token mapping is required"); //$NON-NLS-1$
    }
  }

  @Override
  protected void doActivate() throws Exception
  {
    if (tokenDigests.isEmpty())
    {
      Map<String, TokenDigest> mappings = new LinkedHashMap<>();

      for (TokenMapping mapping : pendingMappings)
      {
        byte[] digest = digest(mapping.token);
        String digestKey = Base64.getEncoder().encodeToString(digest);

        TokenDigest existing = mappings.get(digestKey);
        if (existing != null && !existing.userID.equals(mapping.userID))
        {
          throw new IllegalArgumentException("A bearer token must map to exactly one userID"); //$NON-NLS-1$
        }

        mappings.putIfAbsent(digestKey, new TokenDigest(digest, mapping.userID));
      }

      tokenDigests = List.copyOf(mappings.values());
      pendingMappings.clear();
      pendingMappings = null;
    }
  }

  private CDORestAuthenticationException authenticationFailure()
  {
    return new CDORestAuthenticationException("Valid bearer credentials are required.", getChallenge()); //$NON-NLS-1$
  }

  private static byte[] digest(String token)
  {
    try
    {
      return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)); //$NON-NLS-1$
    }
    catch (NoSuchAlgorithmException ex)
    {
      throw new IllegalStateException("SHA-256 is unavailable", ex); //$NON-NLS-1$
    }
  }

  private static String convert(IManagedContainer container, String value)
  {
    return value == null ? null : StringUtil.convert(value, container);
  }

  /**
   * Holds a configured token only until activation hashes it.
   *
   * @author Eike Stepper
   */
  private static final class TokenMapping
  {
    public final String token;

    public final String userID;

    public TokenMapping(String token, String userID)
    {
      this.token = token;
      this.userID = userID;
    }
  }

  /**
   * Holds the runtime digest for one authenticated user ID.
   *
   * @author Eike Stepper
   */
  private static final class TokenDigest
  {
    public final byte[] digest;

    public final String userID;

    public TokenDigest(byte[] digest, String userID)
    {
      this.digest = digest;
      this.userID = userID;
    }
  }
}
