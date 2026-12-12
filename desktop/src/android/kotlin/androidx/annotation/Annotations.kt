package androidx.annotation

@Retention(AnnotationRetention.SOURCE) annotation class StringRes
@Retention(AnnotationRetention.SOURCE) annotation class PluralsRes
@Retention(AnnotationRetention.SOURCE) annotation class ArrayRes
@Retention(AnnotationRetention.SOURCE) annotation class DrawableRes
@Retention(AnnotationRetention.SOURCE) annotation class RequiresApi(val value: Int = 0, val api: Int = 0)
@Retention(AnnotationRetention.SOURCE) annotation class OptIn(vararg val markerClass: kotlin.reflect.KClass<out Annotation>)
@Retention(AnnotationRetention.SOURCE) annotation class Keep
