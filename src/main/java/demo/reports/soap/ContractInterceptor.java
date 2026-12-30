package demo.reports.soap;

import demo.reports.support.Bugs;
import demo.reports.support.DomainException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.ws.context.MessageContext;
import org.springframework.ws.server.endpoint.interceptor.EndpointInterceptorAdapter;

/** Checks every request against the XSD, and in test mode every answer too. */
@Component
class ContractInterceptor extends EndpointInterceptorAdapter {
  private final Contract contract;
  private final Bugs bugs;
  private final boolean testMode;

  ContractInterceptor(Contract contract, Bugs bugs, @Value("${demo.test-mode:false}") boolean testMode) {
    this.contract = contract;
    this.bugs = bugs;
    this.testMode = testMode;
  }

  @Override public boolean handleRequest(MessageContext context, Object endpoint) throws Exception {
    var violation = contract.check(context.getRequest().getPayloadSource());
    if (violation.isPresent()) throw DomainException.validation(violation.get().field(), violation.get().message());
    return true;
  }

  @Override public boolean handleResponse(MessageContext context, Object endpoint) throws Exception {
    // The bug switch only helps if the broken answer reaches the client.
    if (!testMode || bugs.isOn(Bugs.CONTRACT_BREAK)) return true;
    var violation = contract.check(context.getResponse().getPayloadSource());
    if (violation.isPresent()) throw new IllegalStateException("Answer breaks the contract: " + violation.get());
    return true;
  }
}
