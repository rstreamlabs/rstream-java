package io.rstream;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import rstream.io_rstrm.protobuf.Rstream;

/** Private guest inputs for a published HTTP endpoint. */
public final class GuestAccess {
  private final String method;
  private final Rstream.GuestAccess policy;

  private GuestAccess(String method, Rstream.GuestAccess.Builder builder) {
    this.method = method;
    this.policy = builder.build();
  }

  public static GuestAccess email(List<String> addresses, List<String> domains) {
    var a = List.copyOf(addresses);
    var d = List.copyOf(domains);
    if (a.size() + d.size() == 0 || a.size() + d.size() > 128) throw invalid();
    for (var address : a) {
      int at = address.indexOf('@');
      if (at < 1 || at > 64 || address.getBytes(StandardCharsets.UTF_8).length > 254)
        throw invalid();
      String local = address.substring(0, at);
      if (local.getBytes(StandardCharsets.UTF_8).length > 64
          || local.startsWith(".")
          || local.endsWith(".")
          || local.contains("..")
          || !local.codePoints().allMatch(GuestAccess::validLocalCharacter)) throw invalid();
      domain(address.substring(at + 1));
    }
    d.forEach(GuestAccess::domain);
    return new GuestAccess(
        "email", Rstream.GuestAccess.newBuilder().addAllEmails(a).addAllEmailDomains(d));
  }

  public static GuestAccess googleWorkspace(String domain) {
    domain(domain);
    return new GuestAccess(
        "google_workspace", Rstream.GuestAccess.newBuilder().setGoogleWorkspace(domain));
  }

  public static GuestAccess githubOrg(String name) {
    if (!name.matches("(?i)[a-z0-9](?:[a-z0-9-]{0,37}[a-z0-9])?") || name.contains("--"))
      throw invalid();
    return new GuestAccess("github_org", Rstream.GuestAccess.newBuilder().setGithubOrg(name));
  }

  public static GuestAccess microsoftTenant(java.util.UUID tenant) {
    return new GuestAccess(
        "microsoft_tenant", Rstream.GuestAccess.newBuilder().setMicrosoftTenant(tenant.toString()));
  }

  public static GuestAccess password(String secret) {
    if (secret.strip().codePoints().count() < 16
        || secret.getBytes(StandardCharsets.UTF_8).length > 256
        || secret.toLowerCase(Locale.ROOT).codePoints().distinct().count() < 6
        || secret.indexOf(0) >= 0
        || secret.contains("\r")
        || secret.contains("\n")) throw invalid();
    return new GuestAccess("password", Rstream.GuestAccess.newBuilder().setPassword(secret));
  }

  public GuestAccess until(Instant end) {
    if (!Objects.requireNonNull(end).isAfter(Instant.now())) throw invalid();
    return new GuestAccess(method, policy.toBuilder().setUntil(end.toString()));
  }

  private static boolean validLocalCharacter(int c) {
    if (c < 128) return Character.isLetterOrDigit(c) || ".!#$%&'*+-/=?^_~`{|}".indexOf(c) >= 0;
    return !Character.isWhitespace(c) && Character.getType(c) != Character.SURROGATE;
  }

  private static void domain(String name) {
    if (name.length() > 253
        || !name.matches(
            "(?i)[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:[.][a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+"))
      throw invalid();
  }

  private static IllegalArgumentException invalid() {
    return new IllegalArgumentException("Invalid guest method, recipients or deadline.");
  }

  public String method() {
    return method;
  }

  Rstream.GuestAccess wire() {
    if (!policy.getUntil().isEmpty() && !Instant.parse(policy.getUntil()).isAfter(Instant.now()))
      throw invalid();
    return policy;
  }

  Map<String, Object> bounds() {
    var out = new LinkedHashMap<String, Object>();
    var value = wire();
    if (!value.getUntil().isEmpty()) out.put("until", value.getUntil());
    if (value.getEmailsCount() > 0) out.put("emails", value.getEmailsList());
    if (value.getEmailDomainsCount() > 0) out.put("emailDomains", value.getEmailDomainsList());
    if (!value.getGoogleWorkspace().isEmpty())
      out.put("googleWorkspace", value.getGoogleWorkspace());
    if (!value.getGithubOrg().isEmpty()) out.put("githubOrg", value.getGithubOrg());
    if (!value.getMicrosoftTenant().isEmpty())
      out.put("microsoftTenant", value.getMicrosoftTenant());
    if (method.equals("password"))
      throw new IllegalArgumentException("Use createPasswordTunnels without a secret.");
    return Map.copyOf(out);
  }

  @Override
  public String toString() {
    return "GuestAccess[" + method + "]";
  }
}
