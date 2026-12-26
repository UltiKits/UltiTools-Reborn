package com.ultikits.testfixtures.livereplacement.ledgernext;

import com.google.gson.TypeAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;
import com.ultikits.testfixtures.livereplacement.LedgerCopy;
import java.io.IOException;

/** Reads a note as a number, and runs the code a test asks for while it does. */
public class NoteAdapter extends TypeAdapter<Integer> {
    @Override
    public Integer read(JsonReader in) throws IOException {
        LedgerCopy.Hook.READ_NOTE.run();
        if (in.peek() == JsonToken.NULL) {
            in.nextNull();
            return null;
        }
        return in.nextInt();
    }

    @Override
    public void write(JsonWriter out, Integer note) throws IOException {
        out.value(note);
    }
}
