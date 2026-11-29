/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.autoconfigure.model;

import dev.learning.xapi.jackson.XapiStrictLocaleModule;
import dev.learning.xapi.jackson.XapiStrictNullValuesModule;
import dev.learning.xapi.jackson.XapiStrictObjectTypeModule;
import dev.learning.xapi.jackson.XapiStrictTimestampModule;
import dev.learning.xapi.model.validation.disableable.ValidatorDisabler;
import dev.learning.xapi.model.validation.internal.validators.ActivityDefinitionValidator;
import dev.learning.xapi.model.validation.internal.validators.ActorValidator;
import dev.learning.xapi.model.validation.internal.validators.AuthorityValidator;
import dev.learning.xapi.model.validation.internal.validators.HasSchemeValidatorForUri;
import dev.learning.xapi.model.validation.internal.validators.MboxValidator;
import dev.learning.xapi.model.validation.internal.validators.NotUndeterminedValidator;
import dev.learning.xapi.model.validation.internal.validators.ScaledScoreValidator;
import dev.learning.xapi.model.validation.internal.validators.ScoreValidator;
import dev.learning.xapi.model.validation.internal.validators.StatementPlatformValidator;
import dev.learning.xapi.model.validation.internal.validators.StatementRevisionValidator;
import dev.learning.xapi.model.validation.internal.validators.StatementVerbValidator;
import dev.learning.xapi.model.validation.internal.validators.StatementsValidator;
import dev.learning.xapi.model.validation.internal.validators.VariantValidatorForUuid;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.boot.http.converter.autoconfigure.ServerHttpMessageConvertersCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.type.LogicalType;

/**
 * Configures xAPI model validation and JSON mapping.
 *
 * <p>For direct xAPI JSON reads or writes, inject a {@link JsonMapper} qualified with {@code
 * xapiJsonMapper}.
 *
 * @author István Rátkai (Selindek)
 */
@AutoConfiguration
@EnableConfigurationProperties(XapiModelAutoConfiguration.JacksonValidationProperties.class)
public class XapiModelAutoConfiguration {

  @Bean(defaultCandidate = false)
  @Qualifier("xapiJsonMapper")
  JsonMapper xapiJsonMapper(JacksonValidationProperties properties) {
    var builder =
        JsonMapper.builder()
            .enable(DeserializationFeature.ACCEPT_SINGLE_VALUE_AS_ARRAY)
            // The existing models have constant final objectType fields.
            .enable(MapperFeature.ALLOW_FINAL_FIELDS_AS_MUTATORS)
            .disable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .configure(
                DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, properties.validateProperties())
            .configure(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, properties.validateJson());

    if (properties.validateObjectType()) {
      builder.addModule(new XapiStrictObjectTypeModule());
    }
    if (properties.validateLocale()) {
      builder.addModule(new XapiStrictLocaleModule());
    }
    if (properties.validateTimestamp()) {
      builder.addModule(new XapiStrictTimestampModule());
    }
    if (properties.validateNullValues()) {
      builder.addModule(new XapiStrictNullValuesModule());
    }
    if (properties.validateLiterals()) {
      builder.withCoercionConfig(
          LogicalType.Boolean,
          config -> config.setCoercion(CoercionInputShape.String, CoercionAction.Fail));
      builder.withCoercionConfig(
          LogicalType.Textual,
          config -> config.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail));
      builder.withCoercionConfig(
          LogicalType.Float,
          config -> config.setCoercion(CoercionInputShape.String, CoercionAction.Fail));
      builder.withCoercionConfig(
          LogicalType.Integer,
          config -> config.setCoercion(CoercionInputShape.String, CoercionAction.Fail));
    }

    return builder.build();
  }

  @ConfigurationProperties("xapi.model")
  record JacksonValidationProperties(
      @DefaultValue("true") boolean validateJson,
      @DefaultValue("true") boolean validateProperties,
      @DefaultValue("true") boolean validateObjectType,
      @DefaultValue("true") boolean validateLocale,
      @DefaultValue("true") boolean validateTimestamp,
      @DefaultValue("true") boolean validateNullValues,
      @DefaultValue("true") boolean validateLiterals) {}

  @Configuration(proxyBeanMethods = false)
  @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
  static class XapiWebConfiguration {

    @Bean
    ServerHttpMessageConvertersCustomizer xapiHttpMessageConverters(
        @Qualifier("xapiJsonMapper") JsonMapper mapper) {
      return builder -> builder.addCustomConverter(new XapiJacksonHttpMessageConverter(mapper));
    }
  }

  /**
   * ValidateActivityDefinitionPostProcessor.
   *
   * @return the bean post processor
   */
  @Bean
  @ConditionalOnProperty(name = "xapi.model.validateActivityDefinition", havingValue = "false")
  public BeanPostProcessor validateActivityDefinitionPostProcessor() {
    return new BeanPostProcessor() {
      @Override
      public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof ActivityDefinitionValidator validator) {
          validator.setDisabler(ValidatorDisabler.DEFAULT_DISABLER);
        }
        return bean;
      }
    };
  }

  /**
   * ValidateActorPostProcessor.
   *
   * @return the bean post processor
   */
  @Bean
  @ConditionalOnProperty(name = "xapi.model.validateActor", havingValue = "false")
  public BeanPostProcessor validateActorPostProcessor() {
    return new BeanPostProcessor() {
      @Override
      public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof ActorValidator validator) {
          validator.setDisabler(ValidatorDisabler.DEFAULT_DISABLER);
        }
        return bean;
      }
    };
  }

  /**
   * ValidateAuthorityPostProcessor.
   *
   * @return the bean post processor
   */
  @Bean
  @ConditionalOnProperty(name = "xapi.model.validateAuthority", havingValue = "false")
  public BeanPostProcessor validateAuthorityPostProcessor() {
    return new BeanPostProcessor() {
      @Override
      public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof AuthorityValidator validator) {
          validator.setDisabler(ValidatorDisabler.DEFAULT_DISABLER);
        }
        return bean;
      }
    };
  }

  /**
   * ValidateUriSchemePostProcessor.
   *
   * @return the bean post processor
   */
  @Bean
  @ConditionalOnProperty(name = "xapi.model.validateUriScheme", havingValue = "false")
  public BeanPostProcessor validateUriSchemePostProcessor() {
    return new BeanPostProcessor() {
      @Override
      public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof HasSchemeValidatorForUri validator) {
          validator.setDisabler(ValidatorDisabler.DEFAULT_DISABLER);
        }
        return bean;
      }
    };
  }

  /**
   * ValidateMboxPostProcessor.
   *
   * @return the bean post processor
   */
  @Bean
  @ConditionalOnProperty(name = "xapi.model.validateMbox", havingValue = "false")
  public BeanPostProcessor validateMboxPostProcessor() {
    return new BeanPostProcessor() {
      @Override
      public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof MboxValidator validator) {
          validator.setDisabler(ValidatorDisabler.DEFAULT_DISABLER);
        }
        return bean;
      }
    };
  }

  /**
   * ValidateLocaleNotUndeterminedPostProcessor.
   *
   * @return the bean post processor
   */
  @Bean
  @ConditionalOnProperty(name = "xapi.model.validateLocaleNotUndetermined", havingValue = "false")
  public BeanPostProcessor validateLocaleNotUndeterminedPostProcessor() {
    return new BeanPostProcessor() {
      @Override
      public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof NotUndeterminedValidator validator) {
          validator.setDisabler(ValidatorDisabler.DEFAULT_DISABLER);
        }
        return bean;
      }
    };
  }

  /**
   * ValidateScaledScorePostProcessor.
   *
   * @return the bean post processor
   */
  @Bean
  @ConditionalOnProperty(name = "xapi.model.validateScaledScore", havingValue = "false")
  public BeanPostProcessor validateScaledScorePostProcessor() {
    return new BeanPostProcessor() {
      @Override
      public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof ScaledScoreValidator validator) {
          validator.setDisabler(ValidatorDisabler.DEFAULT_DISABLER);
        }
        return bean;
      }
    };
  }

  /**
   * ValidateScorePostProcessor.
   *
   * @return the bean post processor
   */
  @Bean
  @ConditionalOnProperty(name = "xapi.model.validateScore", havingValue = "false")
  public BeanPostProcessor validateScorePostProcessor() {
    return new BeanPostProcessor() {
      @Override
      public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof ScoreValidator validator) {
          validator.setDisabler(ValidatorDisabler.DEFAULT_DISABLER);
        }
        return bean;
      }
    };
  }

  /**
   * ValidateStatementPlatformPostProcessor.
   *
   * @return the bean post processor
   */
  @Bean
  @ConditionalOnProperty(name = "xapi.model.validateStatementPlatform", havingValue = "false")
  public BeanPostProcessor validateStatementPlatformPostProcessor() {
    return new BeanPostProcessor() {
      @Override
      public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof StatementPlatformValidator validator) {
          validator.setDisabler(ValidatorDisabler.DEFAULT_DISABLER);
        }
        return bean;
      }
    };
  }

  /**
   * ValidateStatementRevisionPostProcessor.
   *
   * @return the bean post processor
   */
  @Bean
  @ConditionalOnProperty(name = "xapi.model.validateStatementRevision", havingValue = "false")
  public BeanPostProcessor validateStatementRevisionPostProcessor() {
    return new BeanPostProcessor() {
      @Override
      public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof StatementRevisionValidator validator) {
          validator.setDisabler(ValidatorDisabler.DEFAULT_DISABLER);
        }
        return bean;
      }
    };
  }

  /**
   * ValidateStatementListIdsPostProcessor.
   *
   * @return the bean post processor
   */
  @Bean
  @ConditionalOnProperty(name = "xapi.model.validateStatementListIds", havingValue = "false")
  public BeanPostProcessor validateStatementListIdsPostProcessor() {
    return new BeanPostProcessor() {
      @Override
      public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof StatementsValidator validator) {
          validator.setDisabler(ValidatorDisabler.DEFAULT_DISABLER);
        }
        return bean;
      }
    };
  }

  /**
   * ValidateStatementVerbPostProcessor.
   *
   * @return the bean post processor
   */
  @Bean
  @ConditionalOnProperty(name = "xapi.model.validateStatementVerb", havingValue = "false")
  public BeanPostProcessor validateStatementVerbPostProcessor() {
    return new BeanPostProcessor() {
      @Override
      public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof StatementVerbValidator validator) {
          validator.setDisabler(ValidatorDisabler.DEFAULT_DISABLER);
        }
        return bean;
      }
    };
  }

  /**
   * ValidateUuidVariantPostProcessor.
   *
   * @return the bean post processor
   */
  @Bean
  @ConditionalOnProperty(name = "xapi.model.validateUuidVariant", havingValue = "false")
  public BeanPostProcessor validateUuidVariantPostProcessor() {
    return new BeanPostProcessor() {
      @Override
      public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof VariantValidatorForUuid validator) {
          validator.setDisabler(ValidatorDisabler.DEFAULT_DISABLER);
        }
        return bean;
      }
    };
  }
}
