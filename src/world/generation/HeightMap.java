package world.generation;

/**
 * Physical heights, boundary and cached starting-component membership; never palette-tone indices.
 */
public final class HeightMap {
    public final int width, height;
    private final byte[][] heights;
    private art.TerrainStair[][] stairs;
    final boolean[][] playable, reachable;
    final int[][] formation;
    private CliffStatistics cliffStatistics;
    private java.util.List<Integer> pondApproaches = java.util.List.of();

    /** Returns the current pond approaches value. */
    public java.util.List<Integer> pondApproaches() {
        return pondApproaches;
    }

    /** Performs the pond approaches operation for HeightMap. */
    void pondApproaches(java.util.List<Integer> cells) {
        pondApproaches = java.util.List.copyOf(cells);
    }

    /** Resolves the formation result used by HeightMap. */
    public int formation(int x, int y) {
        return inside(x, y) ? formation[x][y] : 0;
    }

    /** Returns the current cliff statistics value. */
    public CliffStatistics cliffStatistics() {
        return cliffStatistics;
    }

    /** Performs the cliff statistics operation for HeightMap. */
    void cliffStatistics(CliffStatistics value) {
        cliffStatistics = value;
    }

    private String diagnostic = "Elevation not finalized";
    private java.util.List<String> debugLines = java.util.List.of(diagnostic);

    /** Returns the current debug lines value. */
    public java.util.List<String> debugLines() {
        return debugLines;
    }

    /** Creates a HeightMap instance and initializes the state required by its collaborators. */
    HeightMap(int width, int height) {
        this.width = width;
        this.height = height;
        formation = new int[width][height];
        heights = new byte[width][height];
        playable = new boolean[width][height];
        reachable = new boolean[width][height];
    }

    public static HeightMap authored(java.util.Properties town, int size) {
        if (town.stringPropertyNames().stream().noneMatch(key -> key.startsWith("height.") || key.startsWith("stair."))) return null;
        var map = new HeightMap(size, size);
        for (int row = 0; row < size; row++)
            for (int col = 0; col < size; col++) {
                map.set(col, row, authoring.TownFiles.elevation(town, col, row));
                map.playable[col][row] = true;
                map.setStair(col,row,authoring.TownFiles.stair(town,col,row));
            }
        return map;
    }

    /** Evaluates the inside condition for HeightMap. */
    public boolean inside(int x, int y) {
        return x >= 0 && y >= 0 && x < width && y < height;
    }

    /** Resolves the at result used by HeightMap. */
    public int at(int x, int y) {
        return heights[Math.max(0, Math.min(width - 1, x))][Math.max(0, Math.min(height - 1, y))];
    }

    /** Performs the set operation for HeightMap. */
    void set(int x, int y, int height) {
        heights[x][y] = (byte) height;
    }

    /** Evaluates the playable condition for HeightMap. */
    public boolean playable(int x, int y) {
        return inside(x, y) && playable[x][y];
    }

    void setStair(int x,int y,art.TerrainStair direction){
        if(direction==null && stairs==null)return;
        if(stairs==null)stairs=new art.TerrainStair[width][height];
        stairs[x][y]=direction;
    }

    public art.TerrainStair stair(int x,int y){
        if(stairs==null || !playable(x,y))return null;
        var direction=stairs[x][y];
        if(direction==null)return null;
        int highX=x+direction.dx,highY=y+direction.dy,lowX=x-direction.dx,lowY=y-direction.dy;
        return playable(highX,highY) && playable(lowX,lowY)
                && at(highX,highY)==at(x,y)+1 && at(lowX,lowY)==at(x,y)?direction:null;
    }

    public boolean connects(int x,int y,int nx,int ny){
        if(!playable(nx,ny))return false;
        int height=at(x,y),next=at(nx,ny);
        if(stairs==null)return height==next;
        var from=stair(x,y);
        var to=stair(nx,ny);
        int dx=nx-x,dy=ny-y;
        if(from!=null && (from.dx*dx+from.dy*dy)!=(next>height?1:-1))return false;
        if(to!=null && (to.dx*dx+to.dy*dy)!=(height>next?-1:1))return false;
        return height==next || from!=null && next==height+1 || to!=null && height==next+1;
    }

    /** Evaluates the reachable condition for HeightMap. */
    public boolean reachable(int x, int y) {
        return inside(x, y) && reachable[x][y];
    }

    /** Evaluates the flat condition for HeightMap. */
    public boolean flat(int x, int y, int radius) {
        if (!playable(x, y)) return false;
        int h = at(x, y);
        for (int r = y - radius; r <= y + radius; r++)
            for (int c = x - radius; c <= x + radius; c++)
                if (!playable(c, r) || at(c, r) != h) return false;
        return true;
    }

    /** Returns the current diagnostic value. */
    public String diagnostic() {
        return diagnostic;
    }

    /** Performs the diagnostic operation for HeightMap. */
    void diagnostic(String text) {
        diagnostic = text;
        debugLines = java.util.List.of(text.split("\\R"));
    }
}
