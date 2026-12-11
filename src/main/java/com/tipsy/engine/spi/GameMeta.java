package com.tipsy.engine.spi;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface GameMeta {
    String id();

    String name();

    String shortRule();

    int minPlayers() default 2;

    int maxPlayers() default 12;

    PaceTag pace();

    IntensityLevel intensity() default IntensityLevel.NORMAL;

    boolean supportsDisplay() default true;
}
