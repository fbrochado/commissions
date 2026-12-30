package demo.reports.soap;

import java.util.List;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.ws.config.annotation.WsConfigurer;
import org.springframework.ws.context.MessageContext;
import org.springframework.ws.server.EndpointInterceptor;
import org.springframework.ws.server.EndpointInvocationChain;
import org.springframework.ws.server.EndpointMapping;
import org.springframework.ws.server.endpoint.MethodEndpoint;

@Configuration(proxyBeanMethods = false)
class SoapConfig implements WsConfigurer {
  private final ContractInterceptor contract;

  SoapConfig(ContractInterceptor contract) { this.contract = contract; }

  @Override public void addInterceptors(List<EndpointInterceptor> interceptors) { interceptors.add(contract); }

  /** Runs after the sign-in filter, so strangers can't make the server parse XML. */
  @Bean FilterRegistrationBean<RequestGuard> soapRequestGuard() throws Exception {
    var registration = new FilterRegistrationBean<>(new RequestGuard());
    registration.addUrlPatterns("/ws", "/ws/*");
    registration.setOrder(Ordered.LOWEST_PRECEDENCE);
    return registration;
  }

  /** Last in line: without it an unknown operation is an empty HTTP 404 instead of a fault. */
  @Bean @Order(Ordered.LOWEST_PRECEDENCE) EndpointMapping unknownOperation() throws Exception {
    var endpoint = new MethodEndpoint(new UnknownOperation(), "refuse", MessageContext.class);
    return context -> new EndpointInvocationChain(endpoint);
  }

  static class UnknownOperation {
    public void refuse(MessageContext context) { throw new UnsupportedOperationException("No such operation"); }
  }
}
