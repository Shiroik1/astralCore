package art;

public enum Terrain {
    GRASS,
    PATH,
    COBBLE,
    DEEP,
    WATER,
    TERRACE,
    RIM,
    LEDGE,
    STEPS,
    MOSS_PATH,
    LEDGE_WEST,
    LEDGE_EAST;

    public boolean ledge(){
        return this==LEDGE || this==LEDGE_WEST || this==LEDGE_EAST;
    }
}
