package org.example;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;
import javax.xml.stream.*;

public class X1 {
    enum Field { FIRST, LAST, GENDER, CHILDREN, SIBLINGS, NO_SPOUSE }

    enum Kin {
        SPOUSE("spouse", "husband", "wife"), PARENT("parent", "father", "mother"),
        CHILD("child", "son", "daughter"), SIBLING("sibling", "brother", "sister");

        final String neutral, male, female;
        Kin(String neutral, String male, String female) {
            this.neutral = neutral;
            this.male = male;
            this.female = female;
        }
        Kin inverse() {
            return switch (this) {
                case PARENT -> CHILD;
                case CHILD -> PARENT;
                default -> this;
            };
        }
        String tag(String gender) {
            if ("male".equals(gender)) return male;
            if ("female".equals(gender)) return female;
            return neutral;
        }
    }

    record Claim(Kin kin, String target, String gender) {}
    record Pending(Person owner, Claim claim) {}

    static class Facts {
        final EnumMap<Field, String> values = new EnumMap<>(Field.class);

        void put(Field field, String value) {
            String previous = values.putIfAbsent(field, value);
            if (previous != null && !previous.equals(value))
                throw new IllegalArgumentException("Conflicting " + field + ": " + previous + " / " + value);
        }
        void merge(Facts other) { other.values.forEach(this::put); }
        String name() {
            if (!values.containsKey(Field.FIRST) || !values.containsKey(Field.LAST)) return null;
            return values.get(Field.FIRST) + " " + values.get(Field.LAST);
        }
    }

    static class Fragment extends Facts {
        String id;
        final Set<Claim> claims = new LinkedHashSet<>();
    }

    static class Person extends Facts {
        final String id;
        final EnumMap<Kin, Set<String>> links = new EnumMap<>(Kin.class);

        Person(String id) {
            this.id = id;
            for (Kin kin : Kin.values()) links.put(kin, new TreeSet<>());
        }
        int limit(Kin kin) {
            return switch (kin) {
                case SPOUSE -> values.containsKey(Field.NO_SPOUSE) ? 0 : 1;
                case PARENT -> 2;
                case SIBLING -> Integer.parseInt(values.getOrDefault(Field.SIBLINGS, "2147483647"));
                case CHILD -> Integer.parseInt(values.getOrDefault(Field.CHILDREN, "2147483647"));
            };
        }
        boolean hasRoom(Kin kin, Person other) {
            Set<String> known = links.get(kin);
            return known.contains(other.id) || known.size() < limit(kin);
        }
    }

    final Map<String, Person> people = new TreeMap<>();
    final Map<String, List<Person>> names = new HashMap<>();
    final List<Fragment> nameOnly = new LinkedList<>();
    final Set<Pending> pending = new LinkedHashSet<>();
    int expectedPeople = -1, fragments;

    void accept(Person owner, Fragment f) {
        try {
            owner.merge(f);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(owner.id + ": " + e.getMessage(), e);
        }
        for (Claim claim : f.claims) pending.add(new Pending(owner, claim));
    }

    static final Pattern SPACES = Pattern.compile("\\s+");
    static String clean(String value) {
        return value == null ? "" : SPACES.matcher(value.strip()).replaceAll(" ");
    }

    static String attribute(XMLStreamReader xml, String key) {
        return clean(xml.getAttributeValue(null, key));
    }

    static void fullName(Fragment f, String value) {
        if (value.isEmpty()) return;
        String[] parts = value.split(" ", 2);
        if (parts.length != 2) throw new IllegalArgumentException("Incomplete full name: " + value);
        f.put(Field.FIRST, parts[0]);
        f.put(Field.LAST, parts[1]);
    }

    static int number(String value) {
        int n = Integer.parseInt(value);
        if (n < 0) throw new IllegalArgumentException("Negative count: " + value);
        return n;
    }

    static void decode(Fragment f, String tag, String value) {
        if (value.isEmpty() || value.equalsIgnoreCase("UNKNOWN")) return;
        switch (tag) {
            case "id" -> {
                if (f.id != null && !f.id.equals(value))
                    throw new IllegalArgumentException("Conflicting IDs: " + f.id + " / " + value);
                f.id = value;
            }
            case "first", "firstname", "first-name" -> f.put(Field.FIRST, value);
            case "last", "family", "family-name", "surname", "lastname", "last-name" -> f.put(Field.LAST, value);
            case "name", "fullname" -> fullName(f, value);
            case "gender" -> f.put(Field.GENDER, switch (value.toLowerCase(Locale.ROOT)) {
                case "f", "female" -> "female";
                case "m", "male" -> "male";
                default -> throw new IllegalArgumentException("Unknown gender: " + value);
            });
            case "children-number" -> f.put(Field.CHILDREN, Integer.toString(number(value)));
            case "siblings-number" -> f.put(Field.SIBLINGS, Integer.toString(number(value)));
            case "siblings" -> {
                for (String id : value.split(" ")) f.claims.add(new Claim(Kin.SIBLING, id, null));
            }
            default -> {
                String role = tag.equals("spouce") ? "spouse" : tag;
                for (Kin kin : Kin.values()) {
                    if (!Set.of(kin.neutral, kin.male, kin.female).contains(role)) continue;
                    if (kin == Kin.SPOUSE && value.equalsIgnoreCase("NONE")) {
                        f.put(Field.NO_SPOUSE, "true");
                    } else {
                        String gender = role.equals(kin.male) ? "male" : role.equals(kin.female) ? "female" : null;
                        f.claims.add(new Claim(kin, value, gender));
                    }
                    return;
                }
                throw new IllegalArgumentException("Unknown field <" + tag + ">: " + value);
            }
        }
    }

    static void readField(XMLStreamReader xml, Fragment f) throws XMLStreamException {
        String tag = xml.getLocalName();
        boolean hasValue = false;
        for (String key : List.of("value", "val", "id", "ref", "name")) {
            String value = attribute(xml, key);
            if (!value.isEmpty()) {
                decode(f, tag, value);
                hasValue = true;
            }
        }
        StringBuilder text = new StringBuilder();
        while (xml.hasNext()) {
            switch (xml.next()) {
                case XMLStreamConstants.START_ELEMENT -> readField(xml, f);
                case XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA -> text.append(xml.getText());
                case XMLStreamConstants.END_ELEMENT -> {
                    String content = clean(text.toString());
                    if (!hasValue && content.isEmpty() && (tag.equals("spouce") || tag.equals("spouse")))
                        f.put(Field.NO_SPOUSE, "true");
                    else decode(f, tag, content);
                    return;
                }
            }
        }
    }

    void read(Path input) throws IOException, XMLStreamException {
        XMLInputFactory factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        try (InputStream in = new BufferedInputStream(Files.newInputStream(input))) {
            XMLStreamReader xml = factory.createXMLStreamReader(in);
            try {
                xml.nextTag();
                xml.require(XMLStreamConstants.START_ELEMENT, null, "people");
                String count = attribute(xml, "count");
                if (!count.isEmpty()) expectedPeople = number(count);
                while (xml.nextTag() == XMLStreamConstants.START_ELEMENT) {
                    xml.require(XMLStreamConstants.START_ELEMENT, null, "person");
                    Fragment f = new Fragment();
                    for (int i = 0; i < xml.getAttributeCount(); i++)
                        decode(f, xml.getAttributeLocalName(i), clean(xml.getAttributeValue(i)));
                    while (xml.nextTag() == XMLStreamConstants.START_ELEMENT) readField(xml, f);
                    fragments++;
                    if (f.id != null) accept(people.computeIfAbsent(f.id, Person::new), f);
                    else if (f.name() != null) nameOnly.add(f);
                    else throw new IllegalArgumentException("Person has neither ID nor full name");
                }
                while (xml.hasNext()) xml.next();
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Line " + xml.getLocation().getLineNumber() + ": " + e.getMessage(), e);
            } finally {
                xml.close();
            }
        }
    }

    List<Person> targets(String ref) {
        Person byId = people.get(ref);
        return byId == null ? names.getOrDefault(ref, List.of()) : List.of(byId);
    }

    boolean compatible(Person p, Claim claim, Person q) {
        String gender = q.values.get(Field.GENDER);
        return p != q && (claim.gender == null || gender == null || gender.equals(claim.gender))
                && p.hasRoom(claim.kin, q) && q.hasRoom(claim.kin.inverse(), p);
    }

    boolean fits(Person p, Fragment f) {
        for (Map.Entry<Field, String> entry : f.values.entrySet()) {
            String known = p.values.get(entry.getKey());
            if (known != null && !known.equals(entry.getValue())) return false;
        }
        if (f.values.containsKey(Field.NO_SPOUSE) && !p.links.get(Kin.SPOUSE).isEmpty()) return false;
        if (f.values.containsKey(Field.CHILDREN)) {
            String n = f.values.get(Field.CHILDREN);
            if (n != null && p.links.get(Kin.CHILD).size() > number(n)) return false;
        }
        if (f.values.containsKey(Field.SIBLINGS)) {
            String n = f.values.get(Field.SIBLINGS);
            if (n != null && p.links.get(Kin.SIBLING).size() > number(n)) return false;
        }
        for (Claim c : f.claims) {
            boolean found = false;
            for (Person q : targets(c.target)) {
                if (compatible(p, c, q)) { found = true; break; }
            }
            if (!found) return false;
        }
        return true;
    }

    boolean alreadyKnown(Person p, Fragment f) {
        for (Map.Entry<Field, String> entry : f.values.entrySet()) {
            boolean matches = switch (entry.getKey()) {
                case CHILDREN -> number(entry.getValue()) == p.links.get(Kin.CHILD).size();
                case SIBLINGS -> number(entry.getValue()) == p.links.get(Kin.SIBLING).size();
                default -> entry.getValue().equals(p.values.get(entry.getKey()));
            };
            if (!matches) return false;
        }
        for (Claim c : f.claims) {
            boolean found = false;
            for (Person q : targets(c.target)) {
                if (p.links.get(c.kin).contains(q.id)
                        && (c.gender == null || c.gender.equals(q.values.get(Field.GENDER)))) {
                    found = true;
                    break;
                }
            }
            if (!found) return false;
        }
        return true;
    }

    void resolve() {
        for (Person p : people.values()) {
            if (p.name() != null) names.computeIfAbsent(p.name(), k -> new ArrayList<>()).add(p);
        }
        for (Iterator<Fragment> it = nameOnly.iterator(); it.hasNext();) {
            Fragment f = it.next();
            List<Person> candidates = targets(f.name());
            if (candidates.isEmpty()) throw new IllegalArgumentException("No ID for " + f.name());
            if (candidates.size() == 1) {
                accept(candidates.get(0), f);
                it.remove();
            }
        }

        boolean progress;
        do {
            progress = false;
            for (Iterator<Pending> it = pending.iterator(); it.hasNext();) {
                Pending edge = it.next();
                Person p = edge.owner;
                Claim c = edge.claim;
                List<Person> valid = new ArrayList<>();
                for (Person q : targets(c.target)) {
                    if (compatible(p, c, q)) valid.add(q);
                }
                if (valid.isEmpty())
                    throw new IllegalArgumentException(p.id + ": inconsistent or missing " + c);
                if (valid.size() != 1) continue;
                Person q = valid.get(0);
                if (c.gender != null) q.put(Field.GENDER, c.gender);
                p.links.get(c.kin).add(q.id);
                q.links.get(c.kin.inverse()).add(p.id);
                it.remove();
                progress = true;
            }
            for (Iterator<Fragment> it = nameOnly.iterator(); it.hasNext();) {
                Fragment f = it.next();
                List<Person> valid = new ArrayList<>();
                for (Person p : targets(f.name())) {
                    if (fits(p, f)) valid.add(p);
                }
                if (valid.isEmpty()) throw new IllegalArgumentException("Conflicting fragment for " + f.name());
                if (valid.size() == 1) { accept(valid.get(0), f); it.remove(); progress = true; }
            }
        } while (progress && (!pending.isEmpty() || !nameOnly.isEmpty()));

        for (Iterator<Fragment> it = nameOnly.iterator(); it.hasNext();) {
            Fragment f = it.next();
            List<Person> candidates = new ArrayList<>();
            for (Person p : targets(f.name())) {
                if (fits(p, f)) candidates.add(p);
            }
            if (!candidates.isEmpty()) {
                boolean allKnown = true;
                for (Person p : candidates) {
                    if (!alreadyKnown(p, f)) { allKnown = false; break; }
                }
                if (allKnown) it.remove();
            }
        }
        if (!pending.isEmpty() || !nameOnly.isEmpty())
            throw new IllegalArgumentException("Ambiguous references: " + pending.size() + ", fragments: "
                    + nameOnly.size() + ". First: " + (!pending.isEmpty() ? pending.iterator().next().claim : nameOnly.get(0).name()));
    }

    void validate() {
        if (expectedPeople >= 0) checkCount("people", expectedPeople, people.size());
        for (Person p : people.values()) {
            for (Kin kin : List.of(Kin.CHILD, Kin.SIBLING)) {
                Field field = kin == Kin.CHILD ? Field.CHILDREN : Field.SIBLINGS;
                if (p.values.containsKey(field))
                    checkCount(p.id + " " + field, number(p.values.get(field)), p.links.get(kin).size());
            }
        }
    }

    static void checkCount(String label, int expected, int actual) {
        if (expected != actual)
            throw new IllegalArgumentException(label + ": expected " + expected + ", found " + actual);
    }

    void write(Path output) throws IOException, XMLStreamException {
        Path tmp = Files.createTempFile(output.toAbsolutePath().getParent(), ".x1-", ".xml");
        try {
            try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(tmp))) {
                XMLStreamWriter xml = XMLOutputFactory.newFactory().createXMLStreamWriter(out, "UTF-8");
                xml.writeStartDocument("UTF-8", "1.0");
                xml.writeCharacters("\n");
                xml.writeStartElement("people");
                xml.writeAttribute("count", Integer.toString(people.size()));
                for (Person p : people.values()) {
                    xml.writeCharacters("\n  ");
                    xml.writeStartElement("person");
                    xml.writeAttribute("id", p.id);
                    for (Field field : List.of(Field.FIRST, Field.LAST, Field.GENDER)) {
                        if (!p.values.containsKey(field)) continue;
                        String tag = switch (field) {
                            case FIRST -> "first-name";
                            case LAST -> "last-name";
                            default -> "gender";
                        };
                        xml.writeCharacters("\n    ");
                        xml.writeStartElement(tag);
                        xml.writeCharacters(p.values.get(field));
                        xml.writeEndElement();
                    }
                    if (p.values.containsKey(Field.NO_SPOUSE)) {
                        xml.writeCharacters("\n    ");
                        xml.writeEmptyElement("spouse");
                        xml.writeAttribute("status", "none");
                    }
                    for (Kin kin : Kin.values()) {
                        for (String id : p.links.get(kin)) {
                            xml.writeCharacters("\n    ");
                            xml.writeEmptyElement(kin.tag(people.get(id).values.get(Field.GENDER)));
                            xml.writeAttribute("ref", id);
                        }
                    }
                    xml.writeCharacters("\n  ");
                    xml.writeEndElement();
                }
                xml.writeCharacters("\n");
                xml.writeEndElement();
                xml.writeCharacters("\n");
                xml.writeEndDocument();
                xml.close();
            }
            Files.move(tmp, output, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    public static void main(String[] args) {
        if (args.length != 2) {
            System.err.println("Usage: java X1.java INPUT.xml OUTPUT.xml");
            System.exit(2);
        }
        try {
            Path input = Path.of(args[0]), output = Path.of(args[1]);
            if (Files.exists(output) && Files.isSameFile(input, output))
                throw new IOException("Input and output refer to the same file");
            X1 task = new X1();
            task.read(input);
            task.resolve();
            task.validate();
            task.write(output);
            System.out.printf("Validated %,d fragments -> %,d people. Output: %s%n",
                    task.fragments, task.people.size(), output);
        } catch (IOException | XMLStreamException | IllegalArgumentException e) {
            System.err.println(e.getMessage());
            System.exit(1);
        }
    }
}
