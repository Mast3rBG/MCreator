package master.com.mCreator.actor;

/** Something a scene can wait for: an actor arrived somewhere or died. */
public record ActorEvent(Type type, String actor, String other) {

    public enum Type { ARRIVED, DIED }
}
