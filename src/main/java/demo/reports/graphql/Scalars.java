package demo.reports.graphql;

import demo.reports.calc.Decimals;
import graphql.GraphQLContext;
import graphql.execution.CoercedVariables;
import graphql.language.StringValue;
import graphql.language.Value;
import graphql.schema.Coercing;
import graphql.schema.CoercingParseLiteralException;
import graphql.schema.CoercingParseValueException;
import graphql.schema.GraphQLScalarType;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Locale;
import java.util.function.Function;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.graphql.execution.RuntimeWiringConfigurer;

/** Money and Percent are whole cents and basis points in Java, and text with two places on the wire. */
@Configuration
class Scalars {
  @Bean
  RuntimeWiringConfigurer scalarWiring() {
    return wiring -> wiring
        .scalar(scalar("Money", it -> Decimals.format(((Number) it).longValue()), Decimals::parse))
        .scalar(scalar("Percent", it -> Decimals.format(((Number) it).longValue()), Decimals::parse))
        .scalar(scalar("Date", Object::toString, LocalDate::parse))
        .scalar(scalar("DateTime", Object::toString, Instant::parse));
  }

  private static GraphQLScalarType scalar(String name, Function<Object, String> format, Function<String, Object> parse) {
    return GraphQLScalarType.newScalar().name(name).coercing(new TextOnly(name, format, parse)).build();
  }

  /** Takes text only: a JSON number may already have lost precision. */
  private record TextOnly(String name, Function<Object, String> format, Function<String, Object> parse) implements Coercing<Object, String> {
    @Override
    public String serialize(Object value, GraphQLContext context, Locale locale) {
      return format.apply(value);
    }

    @Override
    public Object parseValue(Object input, GraphQLContext context, Locale locale) {
      try {
        if (input instanceof String text) return parse.apply(text);
      } catch (RuntimeException e) {
        // Falls through to the one message below.
      }
      throw new CoercingParseValueException("Not a valid " + name + ": " + input);
    }

    @Override
    public Object parseLiteral(Value<?> input, CoercedVariables variables, GraphQLContext context, Locale locale) {
      try {
        if (input instanceof StringValue text) return parse.apply(text.getValue());
      } catch (RuntimeException e) {
        // Falls through to the one message below.
      }
      throw new CoercingParseLiteralException("Not a valid " + name);
    }

    @Override
    public Value<?> valueToLiteral(Object input, GraphQLContext context, Locale locale) {
      return new StringValue(serialize(input, context, locale));
    }
  }
}
