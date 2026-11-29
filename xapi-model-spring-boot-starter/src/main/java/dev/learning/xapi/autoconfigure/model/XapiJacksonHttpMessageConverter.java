/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.autoconfigure.model;

import dev.learning.xapi.model.Statement;
import org.springframework.core.ResolvableType;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import tools.jackson.databind.json.JsonMapper;

/** Applies the xAPI mapper to HTTP bodies declared as xAPI models or collections of them. */
final class XapiJacksonHttpMessageConverter extends JacksonJsonHttpMessageConverter {

  XapiJacksonHttpMessageConverter(JsonMapper mapper) {
    super(mapper);
  }

  @Override
  public boolean canRead(ResolvableType type, MediaType mediaType) {
    return isXapiBody(type) && super.canRead(type, mediaType);
  }

  @Override
  public boolean canWrite(ResolvableType type, Class<?> valueClass, MediaType mediaType) {
    return (isXapiBody(type) || isXapiModel(ResolvableType.forClass(valueClass)))
        && super.canWrite(type, valueClass, mediaType);
  }

  private static boolean isXapiBody(ResolvableType type) {
    return isXapiModel(type)
        || isXapiModel(type.getComponentType())
        || isXapiModel(type.asCollection().getGeneric());
  }

  private static boolean isXapiModel(ResolvableType type) {
    return type.toClass().getPackageName().equals(Statement.class.getPackageName());
  }
}
