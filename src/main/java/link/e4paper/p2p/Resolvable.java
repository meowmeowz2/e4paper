package link.e4paper.p2p;

public interface Resolvable<T> {
    void resolve(T value);
    void reject(Throwable cause);
}
