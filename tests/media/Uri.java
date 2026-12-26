package android.net;

public final class Uri{
public static final Uri EMPTY=parse("");
private final String name;
private Uri(String name){this.name=name;}
public static Uri parse(String name){return new Uri(name);}
public String toString(){return name;}
public boolean equals(Object o){return o instanceof Uri&&((Uri)o).name.equals(name);}
public int hashCode(){return name.hashCode();}
}
