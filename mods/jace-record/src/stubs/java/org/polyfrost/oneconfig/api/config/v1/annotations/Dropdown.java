package org.polyfrost.oneconfig.api.config.v1.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Stand-in for OneConfig's @Dropdown (compile only): an int field, the index of the chosen option. */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
public @interface Dropdown {
	String title() default "";
	String description() default "";
	String category() default "";
	String subcategory() default "";
	String[] options() default {};
}
