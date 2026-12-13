package com.ultikits.testfixtures.collision;

import com.ultikits.ultitools.annotations.Service;

public class Collision {
    public static class Chat {
        @Service
        public static class PlayerListener {}
    }

    public static class Shop {
        @Service
        public static class PlayerListener {}
    }

    @Service("shared")
    public static class First {}

    @Service("shared")
    public static class Second {}
}
