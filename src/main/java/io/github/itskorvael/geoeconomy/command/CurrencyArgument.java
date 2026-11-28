package io.github.itskorvael.geoeconomy.command;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import io.papermc.paper.command.brigadier.argument.CustomArgumentType;

/**
 * A currency name or symbol typed in a command. Brigadier's own single-word argument only accepts letters, digits and a
 * few punctuation marks, which would make a symbol like {@code €} impossible to type, so this one reads up to the next space.
 * <p>
 * The client checks what is typed against the argument's <em>native</em> type, and a plain word turns the whole command red at
 * the first {@code €} or {@code %}. So the client is told this is the rest-of-line type, which accepts anything and never
 * paints red; the server still reads only up to the next space and checks the rest of the command itself. Every place that
 * uses this argument gives its own suggestions, because the client asks the server for them.
 */
final class CurrencyArgument implements CustomArgumentType<String, String> {

    @Override
    public String parse(StringReader reader) {
        int start = reader.getCursor();
        while (reader.canRead() && !Character.isWhitespace(reader.peek())) {
            reader.skip();
        }
        return reader.getString().substring(start, reader.getCursor());
    }

    @Override
    public ArgumentType<String> getNativeType() {
        return StringArgumentType.greedyString();
    }
}
