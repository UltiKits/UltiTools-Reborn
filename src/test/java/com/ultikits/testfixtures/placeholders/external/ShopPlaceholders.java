package com.ultikits.testfixtures.placeholders.external;

import com.ultikits.ultitools.annotations.Placeholder;
import com.ultikits.ultitools.annotations.Service;

@Service
public class ShopPlaceholders {
    @Placeholder("coins")
    public long coins() {
        return 1200;
    }
}
