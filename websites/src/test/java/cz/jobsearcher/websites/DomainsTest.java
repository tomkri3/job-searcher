package cz.jobsearcher.websites;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class DomainsTest {

  @Test
  void listingPlatformSubdomainsAreNotCompanySites() {
    assertThat(Domains.isAggregator("some-clinic.zdravotniregistr.cz")).isTrue();
    assertThat(Domains.isAggregator("zdravotniregistr.cz")).isTrue();
    assertThat(Domains.isAggregator("prodejna.sluzby.cz")).isTrue();
    assertThat(Domains.isAggregator("www.sluzby.cz")).isTrue();
  }

  @Test
  void websiteBuilderPlatformsStayAllowed() {
    assertThat(Domains.isAggregator("firma.webnode.cz")).isFalse();
    assertThat(Domains.isAggregator("firma.wixsite.com")).isFalse();
    assertThat(Domains.isAggregator("firma.estranky.cz")).isFalse();
    // a look-alike that merely ends with the same letters is not a subdomain
    assertThat(Domains.isAggregator("mysluzby.cz")).isFalse();
  }

  @Test
  void matcherVersionIsBumped() {
    assertThat(WebsiteMatcher.VERSION).isGreaterThanOrEqualTo(4);
  }
}
