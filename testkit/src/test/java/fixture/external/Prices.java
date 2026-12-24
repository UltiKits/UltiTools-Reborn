package fixture.external;

/** What {@link PriceService} offers to modules and other plugins. */
public interface Prices {
    int priceOf(String item);
}
