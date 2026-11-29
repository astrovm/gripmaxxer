package com.astrovm.gripmaxxer.pitest;

import java.util.Set;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.SourceInterpreter;
import org.pitest.mutationtest.engine.MutationDetails;

/** Leaves out visual styling without hiding changes to the UI's state, content or actions. */
final class PresentationOnly {
    private static final String MARKER = "Lcom/astrovm/gripmaxxer/ui/theme/PresentationOnly;";
    private static final String TIMER = "com/astrovm/gripmaxxer/feedback/FloatingTimer";

    private static final Set<String> TEXT_STYLE = Set.of("setTextColor", "setTextSize", "setGravity", "setMaxLines", "setTypeface");
    private static final Set<String> LAYOUT_STYLE = Set.of("setOrientation", "setGravity", "setMinimumWidth", "setPadding", "setBackground");
    private static final Set<String> DRAWABLE_STYLE = Set.of("setColor", "setStroke", "setCornerRadius", "setShape");
    private static final Set<String> ACTION_STYLE = Set.of("setImageResource", "setLayoutParams", "setPadding", "setBackground");

    static boolean at(String owner, MethodNode method, MutationDetails mutation) {
        if (marked(method)) return true;
        if (!mutation.getDescription().startsWith("removed call to ")) return false;
        if (!(method.instructions.get(mutation.getInstructionIndex()) instanceof MethodInsnNode call)) return false;
        return callIsVisual(owner, method, call);
    }

    static boolean callIsVisual(String owner, MethodNode method, MethodInsnNode call) {
        if (owner.equals(TIMER)) return timerStyle(method.name, call.owner, call.name);
        // Android draws and sizes MainActivity's system bars. The actual activity content is tested.
        if (owner.equals("com/astrovm/gripmaxxer/MainActivity") && method.name.equals("onCreate")
            && call.owner.equals("androidx/activity/EdgeToEdge") && call.name.equals("enable")) return true;
        if (!owner.startsWith("com/astrovm/gripmaxxer/ui/")) return false;
        // The selected accent already exposes its state on the swatch. This draws its check mark.
        if (owner.endsWith("/ProfileScreenKt") && method.name.equals("AccentPicker")
            && call.owner.equals(owner) && call.name.equals("SelectedAccentMark")) return true;
        // This balances the empty space in the last row. It never adds or removes an exercise.
        if (owner.endsWith("/WorkoutScreensKt") && method.name.equals("ExerciseGrid")
            && call.owner.equals(owner) && call.name.equals("BalanceExerciseRow")) return true;
        // An icon with no spoken description only decorates the neighboring text or control.
        if (call.owner.equals("androidx/compose/material3/IconKt") && call.name.startsWith("Icon-")) {
            return passesLiteralNull(owner, method, call, 1);
        }
        if (call.owner.equals("androidx/compose/foundation/layout/SpacerKt") && call.name.equals("Spacer")) return true;
        // The entire profile row owns the switch action and semantics. Its read-only control just draws it.
        if (owner.endsWith("/ProfileScreenKt") && method.name.equals("ToggleRow")
            && call.owner.equals("androidx/compose/material3/SwitchKt") && call.name.equals("Switch")) {
            return passesLiteralNull(owner, method, call, 1);
        }
        // These no-content boxes draw only the status dot and the loading screen's background.
        return (owner.endsWith("/WorkoutScreensKt") && method.name.equals("StatusLine")
                || owner.endsWith("/GripmaxxerAppKt") && method.name.equals("Screens"))
            && call.owner.equals("androidx/compose/foundation/layout/BoxKt") && call.name.equals("Box")
            && call.desc.equals("(Landroidx/compose/ui/Modifier;Landroidx/compose/runtime/Composer;I)V");
    }

    private static boolean marked(MethodNode method) {
        if (method.invisibleAnnotations == null) return false;
        for (AnnotationNode annotation : method.invisibleAnnotations) {
            if (annotation.desc.equals(MARKER)) return true;
        }
        return false;
    }

    private static boolean passesLiteralNull(String owner, MethodNode method, MethodInsnNode call, int argument) {
        try {
            var frames = new Analyzer<>(new SourceInterpreter()).analyze(owner, method);
            var frame = frames[method.instructions.indexOf(call)];
            if (frame == null) return false;
            var producers = frame.getStack(frame.getStackSize() - Type.getArgumentTypes(call.desc).length + argument).insns;
            return !producers.isEmpty() && producers.stream().allMatch(producer -> producer.getOpcode() == Opcodes.ACONST_NULL);
        } catch (AnalyzerException e) {
            return false;
        }
    }

    private static boolean timerStyle(String method, String owner, String name) {
        // The timer's native view tree uses these setters only for drawing and spacing.
        // Gesture callbacks, movement math, view attachment and layout updates are still tested.
        return (method.equals("<init>") && owner.equals("android/widget/TextView") && TEXT_STYLE.contains(name))
            || ((method.equals("<init>") || method.equals("createFace"))
                && owner.equals("android/widget/LinearLayout") && LAYOUT_STYLE.contains(name))
            || ((method.equals("<init>") || method.equals("action") || method.equals("update"))
                && owner.equals("android/graphics/drawable/GradientDrawable") && DRAWABLE_STYLE.contains(name))
            || (method.equals("action") && owner.equals("android/widget/ImageView") && ACTION_STYLE.contains(name))
            || (method.equals("action") && owner.equals("android/widget/LinearLayout$LayoutParams")
                && (name.equals("setMarginStart") || name.equals("setMarginEnd")));
    }
}
