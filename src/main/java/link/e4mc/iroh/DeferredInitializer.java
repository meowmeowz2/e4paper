package link.e4mc.iroh;

/**
 * JNI-created deferred object handle used by the Iroh callback dispatcher.
 * Keep the field name and type aligned with the e4all native ABI.
 */
final class DeferredInitializer<T> {
    @SuppressWarnings({"unused", "FieldMayBeFinal"})
    private long ptrDeferredObjectMaker = 0;

    // Instances are created by JNI.
    private DeferredInitializer() {}

    @SuppressWarnings("unchecked")
    T resolve() {
        return (T) Native.resolveDeferredInitializer(this);
    }
}
