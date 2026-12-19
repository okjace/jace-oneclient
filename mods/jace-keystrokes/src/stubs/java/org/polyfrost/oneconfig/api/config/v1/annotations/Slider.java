package org.polyfrost.oneconfig.api.config.v1.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Stand-in for OneConfig's @Slider (compile only). */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
public @interface Slider {
	String title() default "";
	String description() default "";
	String category() default "";
	String subcategory() default "";
	float min() default 0f;
	float max() default 100f;
	float step() default 0f;
}
