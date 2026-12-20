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
package org.eclipse.emf.cdo.server.internal.rest;

import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.server.IRepository;
import org.eclipse.emf.cdo.server.rest.CDORestResponse;

import com.fasterxml.jackson.core.JsonGenerator;

import java.io.IOException;

/**
 * Writes repository-specific REST information from the native repository and deployment configuration.
 *
 * @author Eike Stepper
 */
public final class RepositoryService
{
  private RepositoryService()
  {
  }

  /**
   * Writes the public, non-sensitive information of one REST-exposed repository.
   *
   * @param response the response to write
   * @param alias the lookup name used by REST routes
   * @param repository the native repository
   * @param restAuthenticatorConfigured whether a REST authenticator is configured for this alias
   * @param restAuthenticationRequired whether the REST identity is required for this alias
   * @throws IOException if the response cannot be written
   */
  public static void writeInformation(CDORestResponse response, String alias, IRepository repository, boolean restAuthenticatorConfigured,
      boolean restAuthenticationRequired) throws IOException
  {
    response.setStatus(200);
    response.setHeader("Content-Type", "application/json; charset=utf-8"); //$NON-NLS-1$
    JsonGenerator json = JsonUtil.createGenerator(response.getOutputStream());
    json.writeStartObject();
    json.writeStringField("lookupName", alias); //$NON-NLS-1$
    json.writeStringField("repositoryName", repository.getName()); //$NON-NLS-1$
    json.writeStringField("uuid", repository.getUUID()); //$NON-NLS-1$
    json.writeStringField("mode", repository.getMode().name()); //$NON-NLS-1$
    json.writeStringField("type", repository.getType().name()); //$NON-NLS-1$
    json.writeStringField("state", repository.getState().name()); //$NON-NLS-1$
    json.writeNumberField("creationTimestamp", repository.getCreationTime()); //$NON-NLS-1$
    json.writeStringField("storeType", repository.getStoreType()); //$NON-NLS-1$
    json.writeArrayFieldStart("objectIdTypes"); //$NON-NLS-1$

    for (CDOID.ObjectType objectIDType : repository.getObjectIDTypes())
    {
      json.writeString(objectIDType.name());
    }

    json.writeEndArray();
    json.writeStringField("idGenerationLocation", repository.getIDGenerationLocation().name()); //$NON-NLS-1$
    json.writeStringField("lobDigestAlgorithm", repository.getLobDigestAlgorithm()); //$NON-NLS-1$
    json.writeStringField("commitInfoStorage", repository.getCommitInfoStorage().name()); //$NON-NLS-1$
    json.writeBooleanField("auditing", repository.isSupportingAudits()); //$NON-NLS-1$
    json.writeBooleanField("branching", repository.isSupportingBranches()); //$NON-NLS-1$
    json.writeBooleanField("units", repository.isSupportingUnits()); //$NON-NLS-1$
    json.writeBooleanField("nativeAuthentication", repository.isAuthenticating()); //$NON-NLS-1$
    json.writeBooleanField("nativeAuthorization", repository.isAuthorizing()); //$NON-NLS-1$
    json.writeBooleanField("loginPeeks", repository.isSupportingLoginPeeks()); //$NON-NLS-1$
    json.writeBooleanField("serializingCommits", repository.isSerializingCommits()); //$NON-NLS-1$
    json.writeBooleanField("referentialIntegrity", repository.isEnsuringReferentialIntegrity()); //$NON-NLS-1$
    json.writeBooleanField("operationAuthorization", repository.isAuthorizingOperations()); //$NON-NLS-1$
    json.writeBooleanField("restAuthenticatorConfigured", restAuthenticatorConfigured); //$NON-NLS-1$
    json.writeBooleanField("restAuthenticationRequired", restAuthenticationRequired); //$NON-NLS-1$
    json.writeEndObject();
    JsonUtil.finish(json);
  }
}
