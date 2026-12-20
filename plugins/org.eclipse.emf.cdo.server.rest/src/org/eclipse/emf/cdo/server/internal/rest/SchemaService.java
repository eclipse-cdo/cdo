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

import org.eclipse.emf.cdo.common.model.CDOClassInfo;
import org.eclipse.emf.cdo.common.model.CDOModelUtil;
import org.eclipse.emf.cdo.common.model.CDOPackageInfo;
import org.eclipse.emf.cdo.common.model.CDOPackageUnit;
import org.eclipse.emf.cdo.common.model.EMFUtil;
import org.eclipse.emf.cdo.server.IRepository;
import org.eclipse.emf.cdo.server.rest.CDORestException;
import org.eclipse.emf.cdo.server.rest.CDORestResponse;

import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EClassifier;
import org.eclipse.emf.ecore.EDataType;
import org.eclipse.emf.ecore.EEnum;
import org.eclipse.emf.ecore.EEnumLiteral;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;

import com.fasterxml.jackson.core.JsonGenerator;

import java.io.IOException;
import java.util.Arrays;

/**
 * Serves read-only views of a repository's native package registry and complete CDO package units.
 *
 * @author Eike Stepper
 */
public final class SchemaService
{
  private SchemaService()
  {
  }

  /**
   * Writes package-unit discovery or the metadata for one registered package.
   *
   * @param response the REST response to write
   * @param repository the repository whose package registry is authoritative
   * @param nsURI an exact package namespace URI, or {@code null} to list package units
   * @throws IOException if the response cannot be written
   */
  public static void writePackages(CDORestResponse response, IRepository repository, String nsURI) throws IOException
  {
    CDOPackageInfo selectedInfo = null;

    if (nsURI != null)
    {
      CDOPackageUnit unit = repository.getPackageRegistry().getPackageUnit(nsURI);

      selectedInfo = unit == null ? null : unit.getPackageInfo(nsURI);
      if (selectedInfo == null)
      {
        throw new CDORestException(404, "unknown-package", "The requested package namespace URI is not registered."); //$NON-NLS-1$
      }
    }

    response.setStatus(200);
    response.setHeader("Content-Type", "application/json; charset=utf-8"); //$NON-NLS-1$

    JsonGenerator json = JsonUtil.createGenerator(response.getOutputStream());
    json.writeStartObject();

    if (nsURI != null)
    {
      writePackageInfo(json, selectedInfo);
    }
    else
    {
      CDOPackageUnit[] units = repository.getPackageRegistry().getPackageUnits();
      Arrays.sort(units);
      json.writeArrayFieldStart("packageUnits"); //$NON-NLS-1$

      for (CDOPackageUnit unit : units)
      {
        json.writeStartObject();
        json.writeStringField("id", unit.getID()); //$NON-NLS-1$
        json.writeStringField("type", unit.getType().name()); //$NON-NLS-1$
        json.writeStringField("state", unit.getState().name()); //$NON-NLS-1$
        json.writeNumberField("timestamp", unit.getTimeStamp()); //$NON-NLS-1$

        CDOPackageInfo[] infos = unit.getPackageInfos();
        Arrays.sort(infos);
        json.writeArrayFieldStart("packages"); //$NON-NLS-1$

        for (CDOPackageInfo info : infos)
        {
          json.writeStartObject();
          json.writeStringField("nsURI", info.getPackageURI()); //$NON-NLS-1$
          json.writeStringField("parentURI", info.getParentURI()); //$NON-NLS-1$
          json.writeBooleanField("system", info.isSystemPackage()); //$NON-NLS-1$
          json.writeEndObject();
        }

        json.writeEndArray();
        json.writeEndObject();
      }

      json.writeEndArray();
    }

    json.writeEndObject();
    JsonUtil.finish(json);
  }

  /**
   * Writes metadata for the selected package, including inherited feature declarations and CDO persistence semantics.
   *
   * @param json the JSON generator
   * @param info the selected package description
   * @throws IOException if the JSON response cannot be written
   */
  private static void writePackageInfo(JsonGenerator json, CDOPackageInfo info) throws IOException
  {
    EPackage ePackage = info.getEPackage(true);
    json.writeObjectFieldStart("package"); //$NON-NLS-1$
    json.writeStringField("nsURI", ePackage.getNsURI()); //$NON-NLS-1$
    json.writeStringField("name", ePackage.getName()); //$NON-NLS-1$
    json.writeStringField("nsPrefix", ePackage.getNsPrefix()); //$NON-NLS-1$
    json.writeStringField("parentURI", info.getParentURI()); //$NON-NLS-1$
    json.writeStringField("unit", info.getPackageUnit().getID()); //$NON-NLS-1$
    json.writeArrayFieldStart("classifiers"); //$NON-NLS-1$

    for (EClassifier classifier : ePackage.getEClassifiers())
    {
      json.writeStartObject();
      json.writeStringField("name", classifier.getName()); //$NON-NLS-1$
      json.writeStringField("kind", classifier.eClass().getName()); //$NON-NLS-1$

      if (classifier instanceof EDataType)
      {
        EDataType dataType = (EDataType)classifier;
        json.writeBooleanField("serializable", dataType.isSerializable()); //$NON-NLS-1$

        if (dataType.getInstanceClassName() != null)
        {
          json.writeStringField("instanceClassName", dataType.getInstanceClassName()); //$NON-NLS-1$
        }
      }

      if (classifier instanceof EClass)
      {
        EClass eClass = (EClass)classifier;
        CDOClassInfo classInfo = CDOModelUtil.getClassInfo(eClass);
        json.writeBooleanField("abstract", eClass.isAbstract()); //$NON-NLS-1$
        json.writeBooleanField("interface", eClass.isInterface()); //$NON-NLS-1$
        json.writeArrayFieldStart("supertypes"); //$NON-NLS-1$

        for (EClass superType : eClass.getESuperTypes())
        {
          json.writeStartObject();
          writeClassifierIdentity(json, superType);
          json.writeEndObject();
        }

        json.writeEndArray();
        json.writeArrayFieldStart("features"); //$NON-NLS-1$

        for (EStructuralFeature feature : eClass.getEAllStructuralFeatures())
        {
          json.writeStartObject();
          json.writeStringField("name", feature.getName()); //$NON-NLS-1$
          json.writeStringField("kind", feature instanceof EReference ? "reference" : "attribute"); //$NON-NLS-1$ //$NON-NLS-2$
          json.writeObjectFieldStart("type"); //$NON-NLS-1$
          writeClassifierIdentity(json, feature.getEType());
          json.writeEndObject();
          json.writeObjectFieldStart("declaredBy"); //$NON-NLS-1$
          writeClassifierIdentity(json, feature.getEContainingClass());
          json.writeEndObject();
          json.writeNumberField("lowerBound", feature.getLowerBound()); //$NON-NLS-1$
          json.writeNumberField("upperBound", feature.getUpperBound()); //$NON-NLS-1$
          json.writeBooleanField("ordered", feature.isOrdered()); //$NON-NLS-1$
          json.writeBooleanField("unique", feature.isUnique()); //$NON-NLS-1$
          json.writeBooleanField("changeable", feature.isChangeable()); //$NON-NLS-1$
          json.writeBooleanField("unsettable", feature.isUnsettable()); //$NON-NLS-1$
          json.writeBooleanField("derived", feature.isDerived()); //$NON-NLS-1$
          json.writeBooleanField("transient", feature.isTransient()); //$NON-NLS-1$
          json.writeBooleanField("volatile", feature.isVolatile()); //$NON-NLS-1$
          json.writeBooleanField("persistent", classInfo.isPersistent(feature)); //$NON-NLS-1$

          if (feature.getDefaultValueLiteral() == null)
          {
            json.writeNullField("defaultValueLiteral"); //$NON-NLS-1$
          }
          else
          {
            json.writeStringField("defaultValueLiteral", feature.getDefaultValueLiteral()); //$NON-NLS-1$
          }

          if (feature instanceof EReference)
          {
            EReference reference = (EReference)feature;
            json.writeBooleanField("containment", reference.isContainment()); //$NON-NLS-1$
            json.writeBooleanField("resolveProxies", reference.isResolveProxies()); //$NON-NLS-1$

            EReference opposite = reference.getEOpposite();
            if (opposite != null)
            {
              json.writeObjectFieldStart("opposite"); //$NON-NLS-1$
              json.writeObjectFieldStart("declaredBy"); //$NON-NLS-1$
              writeClassifierIdentity(json, opposite.getEContainingClass());
              json.writeEndObject();
              json.writeStringField("name", opposite.getName()); //$NON-NLS-1$
              json.writeEndObject();
            }
          }

          json.writeEndObject();
        }

        json.writeEndArray();
      }
      else if (classifier instanceof EEnum)
      {
        json.writeArrayFieldStart("literals"); //$NON-NLS-1$

        for (EEnumLiteral literal : ((EEnum)classifier).getELiterals())
        {
          json.writeStartObject();
          json.writeStringField("name", literal.getName()); //$NON-NLS-1$
          json.writeStringField("literal", literal.getLiteral()); //$NON-NLS-1$
          json.writeNumberField("value", literal.getValue()); //$NON-NLS-1$
          json.writeEndObject();
        }

        json.writeEndArray();
      }

      json.writeEndObject();
    }

    json.writeEndArray();
    json.writeEndObject();
  }

  /**
   * Writes the complete top-level EPackage for the package unit containing the requested namespace URI.
   *
   * @param response the REST response to write
   * @param repository the repository whose package registry is authoritative
   * @param nsURI an exact namespace URI identifying a package in the desired package unit
   * @throws IOException if the response cannot be written
   */
  public static void writeEcore(CDORestResponse response, IRepository repository, String nsURI) throws IOException
  {
    CDOPackageUnit unit = repository.getPackageRegistry().getPackageUnit(nsURI);
    CDOPackageInfo info = unit == null ? null : unit.getPackageInfo(nsURI);
    if (info == null)
    {
      throw new CDORestException(404, "unknown-package", "The requested package namespace URI is not registered."); //$NON-NLS-1$
    }

    EPackage topLevelPackage = unit.getTopLevelPackageInfo().getEPackage(true);
    CDOModelUtil.checkCrossResourceURIs(topLevelPackage);
    byte[] bytes = EMFUtil.getEPackageBytes(topLevelPackage, false, repository.getPackageRegistry());
    response.setStatus(200);
    response.setHeader("Content-Type", "application/ecore+xml; charset=utf-8"); //$NON-NLS-1$
    response.setHeader("Content-Length", Integer.toString(bytes.length)); //$NON-NLS-1$
    response.getOutputStream().write(bytes);
    response.getOutputStream().flush();
  }

  private static void writeClassifierIdentity(JsonGenerator json, EClassifier classifier) throws IOException
  {
    json.writeStringField("package", classifier.getEPackage().getNsURI()); //$NON-NLS-1$
    json.writeStringField("name", classifier.getName()); //$NON-NLS-1$
  }
}
