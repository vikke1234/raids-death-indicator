package com.example.utils;

import lombok.extern.slf4j.Slf4j;

import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Computes the internal fraction of a skill
 *
 * <p>
 * It works in the following way:
 * 1. Receive xp drop
 * 2. Look at current possible values (initially 0-9)
 * 3. Branch into once or twice, some xp drops are only possible to receive with the "extra" xp
 * 4. Adjust the filters, for example if you have the filters 0-3 and you receive 22 xp,
 *    this means that it has to be a 21.8 drop because the next hit would be 23.0. This means we
 *    can adjust the filters by 8 and remove any value that didn't wrap, so our new filters would be 8-9
 *    (previously 0-1)
 * 5. goto 1.
 * </p>
 */
@Slf4j
public class PredictionTree {
    public PredictionTree nobxp;

    public PredictionTree bxp;

    /**
     * Set of active filters for the node
     */
    public Set<Integer> available;

    /**
     * Marks whether this is a valid leaf anymore
     */
    public boolean dead = false;

    /**
     * Live leaves of this node, maintained by {@link #insertInto}. Walking the
     * whole tree on every drop is O(nodes) and, because old hypotheses were kept
     * around, that became quadratic over a fight. The root caches its leaves
     * instead.
     */
    private List<PredictionTree> cachedLeaves;

    /**
     * Upper bound on the number of live hypothesis leaves. The carry is a single
     * value, so almost every leaf is redundant; without a bound the tree doubles
     * on every drop whenever the xp moves the fraction only a little (e.g. a
     * 1/5-rate enemy), which grows without limit.
     */
    private static final int MAX_LEAVES = 64;

    public PredictionTree() { }

    public static PredictionTree createRoot() {
        PredictionTree root = new PredictionTree();
        root.available = IntStream.rangeClosed(0, 9).boxed().collect(Collectors.toSet());
        return root;
    }

    @Override
    public String toString() {
        return available.toString();
    }

    public int getFrac() {
        List<PredictionTree> leaves = getLeaves(this);
        if (leaves.size() != 1) {
            // Should always be possible to determine
            return -2;
        }

        PredictionTree leaf = leaves.get(0);
        if (leaf.available.size() != 1) {
            return -1;
        }
        return getFrac(leaf);
    }

    public static int getFrac(PredictionTree leaf) {
        assert (leaf.available.size() == 1);
        return leaf.available.stream().findFirst().get();
    }

    private PredictionTree createBxp(Set<Integer> avail, int preciseXp) {
        final int frac = preciseXp % 10;
        Set<Integer> newAvail = avail.stream().filter(n -> n + frac >= 10).map(n -> (n + frac) % 10).collect(Collectors.toSet());
        if (newAvail.isEmpty()) {
            return null;
        }
        PredictionTree node = new PredictionTree();
        node.available = newAvail;
        return node;
    }

    private PredictionTree createNoBxp(Set<Integer> avail, int preciseXp) {
        final int frac = preciseXp % 10;
        Set<Integer> newAvail = avail.stream().filter(n -> n + frac < 10).map(n -> (n + frac) % 10).collect(Collectors.toSet());
        if (newAvail.isEmpty()) {
            return null;
        }
        PredictionTree node = new PredictionTree();
        node.available = newAvail;
        return node;
    }

    public void insertInto(int xp, Predictor.Properties properties) {
        if (xp == 0) {
            return;
        }
        // TODO: should this just be passed into the function?
        Predictor.Hit hit = Predictor.findHit(xp, properties);

        List<PredictionTree> leaves = getLeaves(this);

        Trace.predictor("XP({}, scale={}): {} xp, hit={} leaves={} true xp(-1)={} true xp={} true xp(+1)={} target={}",
                properties.skill.getName(), properties.scaling, xp, hit.hit, leaves.size(),
                Predictor.computePrecise(hit.hit - 1, properties) / 10d,
                Predictor.computePrecise(hit.hit, properties) / 10d,
                Predictor.computePrecise(hit.hit + 1, properties) / 10d,
                properties.npc != null
                        ? properties.npc.getName() + "(idx=" + properties.npc.getIndex() + " id=" + properties.npc.getId() + ")"
                        : "<none>");
        if (leaves.isEmpty()) {
            log.debug("Leaves are empty");
        }

        List<PredictionTree> newLeaves = new ArrayList<>();
        for (PredictionTree leaf : leaves) {
            Set<Integer> avail = leaf.available;
            assert (!avail.isEmpty()); // should never be empty, something is wrong
            int phigh = Predictor.computePrecise(hit.hit, properties);
            int plow = Predictor.computePrecise(hit.hit - 1, properties);
            int high = phigh / 10;
            int low = plow / 10;

            if (avail.size() == 1) {
                // When we get to this situation, say we have a 9 here and then
                // we receive a 20 xp drop. This can be either a 19.2 or a 20.6.
                // But now we have what we believe is the fraction, so we check;
                // lets say that the fraction is 9.
                // 20.6 + 9 = 21, we go over the drop so it has to be 19.2
                int precise = Predictor.computePrecise(hit.hit, properties);
                boolean correct = (getFrac(leaf) + precise) / 10 == xp;
                if (!correct) {
                    precise = Predictor.computePrecise(hit.hit - 1, properties);
                }

                if ((precise + getFrac(leaf)) / 10 != xp) {
                    leaf.dead = true;
                    Trace.predictor("  -> leaf dead (frac={} couldn't reconcile drop)", getFrac(leaf));
                    continue;
                }
                final int finalFrac = precise % 10;
                leaf.available = avail.stream()
                        .map(n -> (n + finalFrac) % 10)
                        .collect(Collectors.toSet());

                Trace.predictor("  -> resolved frac, leaf now {}", leaf);
                newLeaves.add(leaf);
                continue;
            }

            // branch on the higher hit
            if (high == xp) {
                leaf.nobxp = createNoBxp(avail, phigh);
                Trace.predictor("  -> nobxp high ({}xp) {}", phigh / 10d, leaf.nobxp);
            } else if (high + 1 == xp) {
                leaf.bxp = createBxp(avail, phigh);
                Trace.predictor("  -> bxp high ({}xp) {}", phigh / 10d, leaf.bxp);
            }

            // branch on the lower hit
            if (low == xp) {
                leaf.nobxp = createNoBxp(avail, plow);
                Trace.predictor("  -> nobxp low ({}xp) {}", plow / 10d, leaf.nobxp);
            } else if (low != 0 && low + 1 == xp) {
                leaf.bxp = createBxp(avail, plow);
                Trace.predictor("  -> bxp low ({}xp) {}", plow / 10d, leaf.bxp);
            }
            leaf.dead = leaf.bxp == null && leaf.nobxp == null;
            if (leaf.dead) {
                Trace.predictor("  -> leaf dead (no branch reconciled)");
            } else {
                if (leaf.nobxp != null) {
                    newLeaves.add(leaf.nobxp);
                }
                if (leaf.bxp != null) {
                    newLeaves.add(leaf.bxp);
                }
            }
        }
        this.cachedLeaves = collapse(newLeaves);
    }

    /**
     * Bounds the tree after a drop. Leaves that track the same set of possible
     * xp fractions are indistinguishable, so duplicates are collapsed; if there
     * are still too many, the least resolved leaves are dropped. This keeps the
     * tree bounded without changing the most-likely hypothesis.
     */
    private List<PredictionTree> collapse(List<PredictionTree> leaves) {
        Set<Set<Integer>> seen = new HashSet<>();
        List<PredictionTree> distinct = new ArrayList<>(leaves.size());
        for (PredictionTree leaf : leaves) {
            if (seen.add(leaf.available)) {
                distinct.add(leaf);
            } else {
                leaf.dead = true;
            }
        }

        if (distinct.size() > MAX_LEAVES) {
            distinct.sort(Comparator.comparingInt(leaf -> leaf.available.size()));
            for (int i = MAX_LEAVES; i < distinct.size(); i++) {
                distinct.get(i).dead = true;
            }
            distinct = new ArrayList<>(distinct.subList(0, MAX_LEAVES));
        }

        // The leaf list is the entire state. Detach the root from the tree that
        // produced it so the discarded hypotheses are not retained; otherwise
        // the node count still grows without bound and the tree eats the heap.
        this.nobxp = null;
        this.bxp = null;
        return distinct;
    }


    /**
     * Finds all the leaves of a tree using depth first search
     * @param tree root of tree
     * @return List of leaves
     */
    public static List<PredictionTree> getLeaves(PredictionTree tree) {
        if (tree.cachedLeaves != null) {
            return tree.cachedLeaves;
        }
        List<PredictionTree> nodes = new ArrayList<>();
        Deque<PredictionTree> stack = new ArrayDeque<>();
        stack.push(tree);

        while (!stack.isEmpty()) {
            PredictionTree node = stack.pop();

            if (isLeaf(node)) {
                nodes.add(node);
                continue;
            }
            if (node.bxp != null) {
                stack.add(node.bxp);
            }
            if (node.nobxp != null) {
                stack.add(node.nobxp);
            }
        }
        return nodes;
    }

    public List<PredictionTree> getLeaves() {
        return PredictionTree.getLeaves(this);
    }

    public static boolean isLeaf(PredictionTree tree) {
        return tree.nobxp == null && tree.bxp == null && !tree.dead;
    }
}
