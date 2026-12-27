package com.example.module;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

public class ScreenWatchAdapter extends RecyclerView.Adapter<ScreenWatchAdapter.RuleViewHolder> {

    public interface OnRuleActionListener {
        void onEdit(ScreenWatchRule rule);
        void onDelete(ScreenWatchRule rule);
    }

    private final ArrayList<ScreenWatchRule> rules = new ArrayList<>();
    private final OnRuleActionListener listener;

    public ScreenWatchAdapter(OnRuleActionListener listener) {
        this.listener = listener;
    }

    public void updateData(List<ScreenWatchRule> newRules) {
        rules.clear();
        rules.addAll(newRules);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public RuleViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_word, parent, false);
        return new RuleViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull RuleViewHolder holder, int position) {
        ScreenWatchRule rule = rules.get(position);
        holder.wordText.setText(rule.word);
        holder.actionText.setText(ScreenWatchAction.formatSummary(rule.actions));

        holder.editButton.setOnClickListener(v -> listener.onEdit(rule));
        holder.deleteButton.setOnClickListener(v -> listener.onDelete(rule));
    }

    @Override
    public int getItemCount() {
        return rules.size();
    }

    static class RuleViewHolder extends RecyclerView.ViewHolder {
        TextView wordText;
        TextView actionText;
        Button editButton;
        Button deleteButton;

        RuleViewHolder(@NonNull View itemView) {
            super(itemView);
            wordText = itemView.findViewById(R.id.word_text);
            actionText = itemView.findViewById(R.id.replacement_text);
            editButton = itemView.findViewById(R.id.btn_edit);
            deleteButton = itemView.findViewById(R.id.btn_delete);
        }
    }
}
