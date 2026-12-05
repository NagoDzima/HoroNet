package io.github.horonet.net.engine;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Union-find over string node ids (L2 broadcast domains). */
final class UnionFind {
    private final Map<String, Integer> ids = new HashMap<>();
    private final List<String> names = new ArrayList<>();
    private int[] parent = new int[64];

    int node(String name) {
        Integer id = ids.get(name);
        if (id != null) {
            return id;
        }
        int n = names.size();
        if (n == parent.length) {
            parent = java.util.Arrays.copyOf(parent, n * 2);
        }
        parent[n] = n;
        names.add(name);
        ids.put(name, n);
        return n;
    }

    boolean has(String name) {
        return ids.containsKey(name);
    }

    int find(int x) {
        while (parent[x] != x) {
            parent[x] = parent[parent[x]];
            x = parent[x];
        }
        return x;
    }

    int find(String name) {
        return find(node(name));
    }

    void union(String a, String b) {
        int ra = find(node(a));
        int rb = find(node(b));
        if (ra != rb) {
            // the smaller name becomes the root: roots are then stable names ("domain signature")
            if (names.get(ra).compareTo(names.get(rb)) <= 0) {
                parent[rb] = ra;
            } else {
                parent[ra] = rb;
            }
        }
    }

    /** Stable name of a domain: its smallest node name. */
    String signature(int root) {
        return names.get(find(root));
    }

    int size() {
        return names.size();
    }

    String name(int id) {
        return names.get(id);
    }
}
