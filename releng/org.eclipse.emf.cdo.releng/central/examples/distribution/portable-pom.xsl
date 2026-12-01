<?xml version="1.0" encoding="UTF-8"?>
<xsl:stylesheet version="1.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">

  <xsl:output method="xml" encoding="UTF-8" indent="yes"/>

  <xsl:param name="examples.cdo.project.release"/>

  <xsl:template match="@*|node()">
    <xsl:copy>
      <xsl:apply-templates select="@*|node()"/>
    </xsl:copy>
  </xsl:template>

  <xsl:template match="*[local-name()='profile'][starts-with(*[local-name()='id'], 'checkout-')]"/>

  <xsl:template match="/*[local-name()='project'][*[local-name()='artifactId']='cdo-examples']/*[local-name()='build']/*[local-name()='pluginManagement']"/>

  <xsl:template match="*[local-name()='cdo.project.release']">
    <xsl:copy>
      <xsl:apply-templates select="@*"/>
      <xsl:value-of select="$examples.cdo.project.release"/>
    </xsl:copy>
  </xsl:template>
  
</xsl:stylesheet>
