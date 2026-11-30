package com.candronex.slices.adapter.ueransim;

import com.candronex.slices.domain.SliceDefinition;
import com.candronex.slices.domain.SliceSession;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Relie les sessions rapportées par {@code nr-cli ps-list} aux slices du drone, par leur DNN.
 * Le rang d'une session ne compte pas : une session ajoutée plus tard garde sa slice.
 */
final class UeSessionList {

    private static final Pattern SESSION = Pattern.compile("^PDU Session(\\d+):", Pattern.MULTILINE);
    private static final Pattern STATE = Pattern.compile("^\\s*state:\\s*(\\S+)", Pattern.MULTILINE);
    private static final Pattern APN = Pattern.compile("^\\s*apn:\\s*(\\S+)", Pattern.MULTILINE);
    private static final Pattern ADDRESS = Pattern.compile("^\\s*address:\\s*(\\d+\\.\\d+\\.\\d+\\.\\d+)", Pattern.MULTILINE);

    private UeSessionList() {
    }

    static List<SliceSession> read(List<SliceDefinition> slices, String psList) {
        List<Entry> entries = parse(psList);
        List<SliceSession> sessions = new ArrayList<>();
        for (SliceDefinition slice : slices) {
            String address = entries.stream()
                    .filter(entry -> entry.active() && entry.apn().equalsIgnoreCase(slice.dnn()))
                    .map(Entry::address)
                    .findFirst()
                    .orElse(null);
            sessions.add(new SliceSession(slice.name(), slice.dnn(), address != null, address));
        }
        return List.copyOf(sessions);
    }

    static List<Entry> parse(String psList) {
        String text = psList == null ? "" : psList;
        List<Entry> entries = new ArrayList<>();
        Matcher header = SESSION.matcher(text);
        List<int[]> blocks = new ArrayList<>();
        while (header.find()) {
            blocks.add(new int[] {header.start(), Integer.parseInt(header.group(1))});
        }
        for (int i = 0; i < blocks.size(); i++) {
            int end = i + 1 < blocks.size() ? blocks.get(i + 1)[0] : text.length();
            String block = text.substring(blocks.get(i)[0], end);
            entries.add(new Entry(blocks.get(i)[1], field(STATE, block), field(APN, block), field(ADDRESS, block)));
        }
        return List.copyOf(entries);
    }

    private static String field(Pattern pattern, String block) {
        Matcher matcher = pattern.matcher(block);
        return matcher.find() ? matcher.group(1) : "";
    }

    /**
     * Une session de {@code ps-list}. Seul l'état {@code PS-ACTIVE} avec une adresse compte comme active.
     *
     * @param id      identifiant PSI de la session, utilisé par {@code ps-release}
     * @param address adresse IPv4, vide tant que la session est en attente
     */
    record Entry(int id, String state, String apn, String address) {
        boolean active() {
            return "PS-ACTIVE".equals(state) && !address.isEmpty();
        }
    }
}
