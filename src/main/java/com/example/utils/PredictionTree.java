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

        // The set of damages that could have produced this displayed drop. A
        // drop only pins one damage when a single point of damage moves the
        // precise xp by >= 10 tenths; at low scaling it brackets several, and
        // the old code (which only tried hit.hit and hit.hit - 1) silently
        // discarded the rest, losing the true carry.
        int loHit = Predictor.lowerBoundHit(xp, properties);

        List<PredictionTree> newLeaves = new ArrayList<>();
        for (PredictionTree leaf : leaves) {
            Set<Integer> avail = leaf.available;
            assert (!avail.isEmpty()); // should never be empty, something is wrong

            for (int d = loHit; d <= hit.hit; d++) {
                int precise = Predictor.computePrecise(d, properties);
                Set<Integer> next = new HashSet<>();
                for (int c : avail) {
                    int sum = precise + c;
                    // Displayed xp is (precise + carry) / 10.
                    if (sum >= 10 * xp && sum <= 10 * xp + 9) {
                        next.add(sum - 10 * xp);
                    }
                }
                if (next.isEmpty()) {
                    continue;
                }
                PredictionTree branch = new PredictionTree();
                branch.available = next;
                addBranch(newLeaves, branch);
            }
        }
        if (newLeaves.isEmpty()) {
            // Every hypothesis was ruled out - a heal, a multi-hit split, a
            // missed drop or some other glitch. Re-seed the full carry range so
            // tracking recovers on the next drop instead of staying dead for
            // the rest of the fight.
            log.debug("All leaves died; re-seeding carry hypotheses");
            newLeaves.add(PredictionTree.createRoot());
        }
        this.cachedLeaves = collapse(newLeaves);
    }

    /** Adds a branch unless an identical carry-set branch is already present. */
    private static void addBranch(List<PredictionTree> branches, PredictionTree branch) {
        if (branch == null) {
            return;
        }
        for (PredictionTree existing : branches) {
            if (existing.available.equals(branch.available)) {
                return;
            }
        }
        branches.add(branch);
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
